package in.triqubits.ratelimiter.store;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class RedisStateStore {

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;

    public RedisStateStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix must not be null");
        if (keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix must not be blank");
        }
    }

    public String get(String key) {
        return redisTemplate.opsForValue().get(prefixKey(key));
    }

    public List<String> multiGet(List<String> keys) {
        return redisTemplate.opsForValue().multiGet(prefixKeys(keys));
    }

    public boolean exists(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(prefixKey(key)));
    }

    public List<Object> execute(String scriptPath, List<String> keys, String... args) {
        return execute(Path.of(Objects.requireNonNull(scriptPath, "scriptPath must not be null")), keys, args);
    }

    public List<Object> execute(Path scriptPath, List<String> keys, String... args) {
        Objects.requireNonNull(scriptPath, "scriptPath must not be null");
        if (!Files.isRegularFile(scriptPath)) {
            throw new IllegalArgumentException("Lua script file does not exist: " + scriptPath);
        }
        String luaScript = readScriptFile(scriptPath);
        RedisScript<List> script = new DefaultRedisScript<>(luaScript, List.class);
        List<String> targetKeys = prefixKeys(keys);
        String[] safeArgs = args == null ? new String[0] : args;
        for (int i = 0; i < safeArgs.length; i++) {
            if (safeArgs[i] == null) {
                throw new IllegalArgumentException("args[" + i + "] must not be null");
            }
        }

        List<?> raw = redisTemplate.execute(script, targetKeys, (Object[]) safeArgs);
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

    private String readScriptFile(Path scriptPath) {
        try {
            String content = Files.readString(scriptPath, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                throw new IllegalArgumentException("Lua script file is blank: " + scriptPath);
            }
            return content;
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read Lua script file: " + scriptPath, ex);
        }
    }

    private String prefixKey(String key) {
        Objects.requireNonNull(key, "key must not be null");
        if (key.isBlank()) {
            throw new IllegalArgumentException("key must not be blank");
        }
        return keyPrefix + ":" + key;
    }

    private List<String> prefixKeys(List<String> keys) {
        Objects.requireNonNull(keys, "keys must not be null");
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("keys must not be empty");
        }
        List<String> result = new ArrayList<>(keys.size());
        for (String key : keys) {
            result.add(prefixKey(key));
        }
        return result;
    }
}
