package in.triqubits.ratelimiter.store;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Algorithm-agnostic Redis storage for rate limiter state backed by Spring Data Redis's
 * {@link StringRedisTemplate}.
 *
 * Supports two patterns:
 *
 *   - Named hash fields ({@link #create}, {@link #read}, {@link #update}, {@link #delete}):
 *       stores one Redis hash per key with algorithm-specific fields such as {@code tokens, ts},
 *       {@code level, ts}, {@code count, window_start}, or {@code tat}.
 *   - Atomic Lua scripts ({@link #runScript}): executes an algorithm's own Lua script for
 *       atomic steps or non-hash structures such as sorted-set sliding window logs. {Planned to implement in future}
 *
 * Include the algorithm or policy name in {@code key} (for example {@code token-bucket:alice})
 * so switching algorithms never collides on existing state. Connection lifecycle and timeouts are
 * owned by the host application's {@code RedisConnectionFactory}; this store does not close the
 * template or factory, and Redis errors propagate as Spring's {@code DataAccessException}.
 */
public class RedisStateStore {

    public static final int DEFAULT_MAX_CACHED_SCRIPTS = 256;

    /** ARGV: ttl in ms, mode (NX or XX), then alternating field/value pairs. */
    private static final DefaultRedisScript<Long> WRITE_SCRIPT = new DefaultRedisScript<>("""
            local exists = redis.call('EXISTS', KEYS[1])
            if ARGV[2] == 'NX' and exists == 1 then return 0 end
            if ARGV[2] == 'XX' and exists == 0 then return 0 end
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], unpack(ARGV, 3))
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;
    private final int maxCachedScripts;
    @SuppressWarnings("rawtypes")
    private final ConcurrentHashMap<String, DefaultRedisScript<List>> scriptCache = new ConcurrentHashMap<>();

    public RedisStateStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this(redisTemplate, keyPrefix, DEFAULT_MAX_CACHED_SCRIPTS);
    }

    public RedisStateStore(StringRedisTemplate redisTemplate, String keyPrefix, int maxCachedScripts) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix must not be null");
        if (keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix must not be blank");
        }
        if (maxCachedScripts < 1) {
            throw new IllegalArgumentException(
                    "maxCachedScripts must be at least 1 (was " + maxCachedScripts + ")");
        }
        this.maxCachedScripts = maxCachedScripts;
    }

    /** Creates the key with the given hash fields and TTL only if the key does not exist. */
    public boolean create(String key, Map<String, String> fields, Duration ttl) {
        return write(key, fields, ttl, "NX");
    }

    /** Replaces all fields of an existing key and resets its TTL; does nothing if absent. */
    public boolean update(String key, Map<String, String> fields, Duration ttl) {
        return write(key, fields, ttl, "XX");
    }

    /** Reads all fields of a hash key, returning empty if absent or expired. */
    public Optional<Map<String, String>> read(String key) {
        String targetKey = prefixed(key);
        Map<Object, Object> raw = redisTemplate.opsForHash().entries(targetKey);
        if (raw == null || raw.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> fields = new LinkedHashMap<>(raw.size());
        raw.forEach((k, v) -> fields.put(String.valueOf(k), String.valueOf(v)));
        return Optional.of(fields);
    }

    /** Deletes a key and returns {@code true} if it existed. */
    public boolean delete(String key) {
        return Boolean.TRUE.equals(redisTemplate.delete(prefixed(key)));
    }

    /**
     * Executes a Lua script with {@code KEYS[1]} set to the prefixed key and {@code args}
     * passed as {@code ARGV[1..n]}, returning numeric results as {@code List<Long>}.
     */
    @SuppressWarnings("rawtypes")
    public List<Long> runScript(String script, String key, String... args) {
        Objects.requireNonNull(script, "script must not be null");
        if (script.isBlank()) {
            throw new IllegalArgumentException("script must not be blank");
        }
        String targetKey = prefixed(key);
        String[] safeArgs = args == null ? new String[0] : args;
        for (int i = 0; i < safeArgs.length; i++) {
            if (safeArgs[i] == null) {
                throw new IllegalArgumentException("args[" + i + "] must not be null");
            }
        }

        DefaultRedisScript<List> redisScript = resolveScript(script);
        List<?> raw = redisTemplate.execute(redisScript, List.of(targetKey), (Object[]) safeArgs);
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Long> result = new ArrayList<>(raw.size());
        for (Object value : raw) {
            result.add(((Number) value).longValue());
        }
        return result;
    }

    @SuppressWarnings("rawtypes")
    private DefaultRedisScript<List> resolveScript(String script) {
        DefaultRedisScript<List> existing = scriptCache.get(script);
        if (existing != null) {
            return existing;
        }
        DefaultRedisScript<List> created = new DefaultRedisScript<>(script, List.class);
        if (scriptCache.size() < maxCachedScripts) {
            scriptCache.putIfAbsent(script, created);
        }
        return created;
    }

    private boolean write(String key, Map<String, String> fields, Duration ttl, String mode) {
        String targetKey = prefixed(key);
        if (fields == null || fields.isEmpty()) {
            throw new IllegalArgumentException("fields must not be empty");
        }
        if (ttl == null || ttl.toMillis() < 1) {
            throw new IllegalArgumentException("ttl must be at least 1 millisecond (was " + ttl + ")");
        }

        List<String> args = new ArrayList<>(fields.size() * 2 + 2);
        args.add(Long.toString(ttl.toMillis()));
        args.add(mode);
        fields.forEach((field, value) -> {
            if (field == null || field.isBlank()) {
                throw new IllegalArgumentException("field name must not be null or blank");
            }
            if (value == null) {
                throw new IllegalArgumentException("field value for '" + field + "' must not be null");
            }
            args.add(field);
            args.add(value);
        });

        Long result = redisTemplate.execute(WRITE_SCRIPT, List.of(targetKey), args.toArray());
        return result != null && result == 1L;
    }

    private String prefixed(String key) {
        Objects.requireNonNull(key, "key must not be null");
        if (key.isBlank()) {
            throw new IllegalArgumentException("key must not be blank");
        }
        return keyPrefix + ":" + key;
    }
}
