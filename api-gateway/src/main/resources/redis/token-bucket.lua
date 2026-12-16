-- Token bucket, one Redis hash per client key. Runs atomically inside Redis, so concurrent gateway instances
-- cannot both take the last token.
-- KEYS[1] = bucket key
-- ARGV[1] = capacity (max burst), ARGV[2] = refill tokens per second
-- Returns {allowed (1/0), whole tokens left, seconds to wait before the next token (0 if allowed)}
local key      = KEYS[1]
local capacity = tonumber(ARGV[1])
local rate     = tonumber(ARGV[2])

-- Use Redis' own clock so gateway servers with different clocks agree.
local t   = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)   -- milliseconds

local data   = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(data[1])
local ts     = tonumber(data[2])
if tokens == nil or ts == nil then
  tokens = capacity
  ts = now
end

-- Refill for the time that passed, never above capacity.
local elapsed = math.max(0, now - ts)
tokens = math.min(capacity, tokens + elapsed * rate / 1000)

local allowed = 0
local retry   = 0
if tokens >= 1 then
  tokens = tokens - 1
  allowed = 1
else
  retry = math.ceil((1 - tokens) / rate)
end

redis.call('HSET', key, 'tokens', tostring(tokens), 'ts', tostring(now))
-- Forget idle clients: after this long the bucket would be full again anyway.
redis.call('PEXPIRE', key, math.ceil(capacity / rate * 1000) + 1000)

return {allowed, math.floor(tokens), retry}
