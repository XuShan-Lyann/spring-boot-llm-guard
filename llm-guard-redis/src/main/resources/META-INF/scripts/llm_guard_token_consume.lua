local key = KEYS[1]
local tokens = tonumber(ARGV[1])
local windowSeconds = tonumber(ARGV[2])

local current = redis.call('INCRBY', key, tokens)
local ttl = redis.call('TTL', key)
if current == tokens or ttl < 0 then
    redis.call('EXPIRE', key, windowSeconds)
end
return current
