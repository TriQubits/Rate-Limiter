-- Token bucket for one key. Refill, decision and save run as one step.
--
-- KEYS[1]  bucket key, already prefixed by the store
-- ARGV[1]  capacity (max tokens, whole number)
-- ARGV[2]  refill tokens per second
-- ARGV[3]  cost (tokens per request)
-- ARGV[4]  now in epoch milliseconds, supplied by the caller
--
-- Returns {allowed, neverAllowed, remaining, retryAfterMs, resetAfterMs}
-- where allowed and neverAllowed are 1 or 0.

if #KEYS ~= 1 then
    return redis.error_reply('RL_ARGS expected 1 key, got ' .. #KEYS)
end
if #ARGV ~= 4 then
    return redis.error_reply('RL_ARGS expected 4 arguments, got ' .. #ARGV)
end

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refillPerSec = tonumber(ARGV[2])
local cost = tonumber(ARGV[3])
local now = tonumber(ARGV[4])

-- checked before any write, so a rejected call leaves the bucket unchanged
if capacity == nil or capacity < 1 or capacity ~= math.floor(capacity) then
    return redis.error_reply('RL_ARGS capacity must be a whole number >= 1, got ' .. ARGV[1])
end
if refillPerSec == nil or refillPerSec ~= refillPerSec
        or refillPerSec <= 0 or refillPerSec == math.huge then
    return redis.error_reply('RL_ARGS refill rate must be a finite number > 0, got ' .. ARGV[2])
end
if cost == nil or cost < 1 or cost ~= math.floor(cost) then
    return redis.error_reply('RL_ARGS cost must be a whole number >= 1, got ' .. ARGV[3])
end
if now == nil or now < 0 or now ~= math.floor(now) then
    return redis.error_reply('RL_ARGS now must be a whole number of milliseconds >= 0, got ' .. ARGV[4])
end

local refillPerMs = refillPerSec / 1000
local EPS = 1e-9

local state = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(state[1])
local lastRefill = tonumber(state[2])
if tokens == nil or lastRefill == nil then
    tokens = capacity
    lastRefill = now
end

-- a backwards clock adds no tokens and does not move the timestamp back
local elapsed = math.max(0, now - lastRefill)
local refilled = math.min(capacity, tokens + elapsed * refillPerMs)
local newLastRefill = math.max(lastRefill, now)

local neverAllowed = cost > capacity
local allowed = (not neverAllowed) and (refilled + EPS >= cost)

local tokensAfter = refilled
if allowed then
    tokensAfter = math.max(0, refilled - cost)
end

local retryAfterMs = 0
if not allowed and not neverAllowed then
    retryAfterMs = math.max(1, math.ceil((cost - refilled) / refillPerMs - EPS))
end

local resetAfterMs = math.ceil((capacity - tokensAfter) / refillPerMs - EPS)
local remaining = math.floor(tokensAfter + EPS)

if resetAfterMs <= 0 then
    -- full bucket holds no information, so drop the key
    redis.call('DEL', key)
else
    redis.call('HSET', key,
        'tokens', string.format('%.17g', tokensAfter),
        'ts', string.format('%.0f', newLastRefill))
    redis.call('PEXPIRE', key, resetAfterMs)
end

return {
    allowed and 1 or 0,
    neverAllowed and 1 or 0,
    remaining,
    retryAfterMs,
    resetAfterMs
}
