package in.triqubits.ratelimiter.store;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runs the algorithms this library ships, each as a Lua script that executes atomically in Redis.
 * Callers choose an algorithm by name. Scripts are loaded from the jar at startup and cannot be
 * added or changed afterwards.
 */
public class RedisStateStore {

    /** Algorithm name to the script location inside the jar. */
    private static final Map<String, String> BUILT_IN_SCRIPTS = Map.of(
            "token-bucket", "lua/token-bucket.lua");

    private static final String SCRIPT_ARGS_ERROR = "RL_ARGS";

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;
    private final Map<String, RedisScript<List>> scripts;

    public RedisStateStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix must not be null");
        if (keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix must not be blank");
        }
        this.scripts = loadBuiltInScripts();
    }

    /** Names of the algorithms this store can run. */
    public Set<String> algorithms() {
        return scripts.keySet();
    }

    public List<Object> execute(String algorithm, String key, String... args) {
        return execute(algorithm, List.of(Objects.requireNonNull(key, "key must not be null")), args);
    }

    public List<Object> execute(String algorithm, List<String> keys, String... args) {
        RedisScript<List> script = scripts.get(Objects.requireNonNull(algorithm, "algorithm must not be null"));
        if (script == null) {
            throw new IllegalArgumentException(
                    "Unknown algorithm '" + algorithm + "'. Available: " + scripts.keySet());
        }
        List<String> targetKeys = prefixKeys(algorithm, keys);
        String[] safeArgs = args == null ? new String[0] : args;
        for (int i = 0; i < safeArgs.length; i++) {
            if (safeArgs[i] == null) {
                throw new IllegalArgumentException("args[" + i + "] must not be null");
            }
        }

        List<?> raw;
        try {
            raw = redisTemplate.execute(script, targetKeys, (Object[]) safeArgs);
        } catch (RuntimeException ex) {
            throw translateScriptError(algorithm, ex);
        }
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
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

    /**
     * Scripts reject bad arguments with an error that starts with {@code RL_ARGS}. Those become
     * IllegalArgumentException for the caller; any other Redis error is passed on unchanged.
     */
    private static RuntimeException translateScriptError(String algorithm, RuntimeException ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains(SCRIPT_ARGS_ERROR)) {
                String detail = message.substring(message.indexOf(SCRIPT_ARGS_ERROR) + SCRIPT_ARGS_ERROR.length()).trim();
                return new IllegalArgumentException(algorithm + ": " + detail, ex);
            }
        }
        return ex;
    }

    private static Map<String, RedisScript<List>> loadBuiltInScripts() {
        Map<String, RedisScript<List>> loaded = new LinkedHashMap<>();
        BUILT_IN_SCRIPTS.forEach((algorithm, location) ->
                loaded.put(algorithm, new DefaultRedisScript<>(readClasspathScript(location), List.class)));
        return Map.copyOf(loaded);
    }

    private static String readClasspathScript(String location) {
        try {
            String content = new ClassPathResource(location).getContentAsString(StandardCharsets.UTF_8);
            if (content.isBlank()) {
                throw new IllegalStateException("Built-in Lua script is blank: " + location);
            }
            return content;
        } catch (IOException ex) {
            throw new UncheckedIOException("Built-in Lua script is missing from the library: " + location, ex);
        }
    }

    private List<String> prefixKeys(String algorithm, List<String> keys) {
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
            result.add(keyPrefix + ":" + algorithm + ":" + key);
        }
        return result;
    }
}
