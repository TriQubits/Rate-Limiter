package in.triqubits.ratelimiter.store;

import org.springframework.core.io.Resource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Executes per-algorithm Lua scripts atomically in Redis via {@link StringRedisTemplate}.
 * Keys are namespaced as {@code <keyPrefix>:<algorithm>:<key>} to isolate algorithm state.
 */
public class RedisStateStore {

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;
    private final ConcurrentHashMap<String, RedisScript<List>> algorithmScripts = new ConcurrentHashMap<>();

    public RedisStateStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix must not be null");
        if (keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix must not be blank");
        }
    }

    public void registerScript(String algorithmName, String luaScript) {
        String normalizedAlgorithm = validateAlgorithm(algorithmName);
        Objects.requireNonNull(luaScript, "luaScript must not be null");
        if (luaScript.isBlank()) {
            throw new IllegalArgumentException("luaScript must not be blank");
        }
        algorithmScripts.put(normalizedAlgorithm, createListScript(luaScript));
    }

    public void registerScript(String algorithmName, Resource scriptResource) {
        String normalizedAlgorithm = validateAlgorithm(algorithmName);
        Objects.requireNonNull(scriptResource, "scriptResource must not be null");
        if (!scriptResource.exists()) {
            throw new IllegalArgumentException("Script resource does not exist: " + scriptResource);
        }
        try {
            String scriptText = scriptResource.getContentAsString(StandardCharsets.UTF_8);
            algorithmScripts.put(normalizedAlgorithm, createListScript(scriptText));
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read Lua script resource: " + scriptResource, ex);
        }
    }

    public boolean hasScript(String algorithmName) {
        return algorithmName != null && !algorithmName.isBlank() && algorithmScripts.containsKey(algorithmName.trim());
    }

    public boolean unregisterScript(String algorithmName) {
        if (algorithmName == null || algorithmName.isBlank()) {
            return false;
        }
        return algorithmScripts.remove(algorithmName.trim()) != null;
    }

    public List<Object> execute(String algorithmName, String key, String... args) {
        return execute(algorithmName, List.of(Objects.requireNonNull(key, "key must not be null")), args);
    }

    public List<Object> execute(String algorithmName, List<String> keys, String... args) {
        String normalizedAlgorithm = validateAlgorithm(algorithmName);
        RedisScript<List> redisScript = algorithmScripts.get(normalizedAlgorithm);
        if (redisScript == null) {
            throw new IllegalArgumentException("No Lua script registered for algorithm name: " + normalizedAlgorithm);
        }

        List<String> targetKeys = prefixKeys(normalizedAlgorithm, keys);
        String[] safeArgs = args == null ? new String[0] : args;
        for (int i = 0; i < safeArgs.length; i++) {
            if (safeArgs[i] == null) {
                throw new IllegalArgumentException("args[" + i + "] must not be null");
            }
        }

        List<?> raw = redisTemplate.execute(redisScript, targetKeys, (Object[]) safeArgs);
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }

        // Normalize numeric Lua replies to Long; keep byte[]/String/other values as String/Object.
        List<Object> result = new ArrayList<>(raw.size());
        for (Object value : raw) {
            if (value instanceof Number number) {
                result.add(number.longValue());
            } else if (value instanceof byte[] bytes) {
                result.add(new String(bytes, StandardCharsets.UTF_8));
            } else {
                result.add(value);
            }
        }
        return result;
    }

    public List<Long> executeLongs(String algorithmName, String key, String... args) {
        return toLongList(execute(algorithmName, key, args));
    }

    public List<Long> executeLongs(String algorithmName, List<String> keys, String... args) {
        return toLongList(execute(algorithmName, keys, args));
    }

    private static List<Long> toLongList(List<Object> values) {
        List<Long> longs = new ArrayList<>(values.size());
        for (Object value : values) {
            if (!(value instanceof Number number)) {
                throw new IllegalStateException("Expected numeric script return value, got: "
                        + (value == null ? "null" : value.getClass().getName()));
            }
            longs.add(number.longValue());
        }
        return longs;
    }

    private static RedisScript<List> createListScript(String scriptText) {
        return new DefaultRedisScript<>(scriptText, List.class);
    }

    private String validateAlgorithm(String algorithmName) {
        Objects.requireNonNull(algorithmName, "algorithm name must not be null");
        if (algorithmName.isBlank()) {
            throw new IllegalArgumentException("algorithm name must not be blank");
        }
        return algorithmName.trim();
    }

    private List<String> prefixKeys(String algorithmName, List<String> keys) {
        Objects.requireNonNull(keys, "keys must not be null");
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("keys must not be empty");
        }
        List<String> result = new ArrayList<>(keys.size());
        for (String key : keys) {
            Objects.requireNonNull(key, "key must not be null");
            if (key.isBlank()) {
                throw new IllegalArgumentException("key must not be blank");
            }
            result.add(keyPrefix + ":" + algorithmName + ":" + key);
        }
        return result;
    }
}