local key = KEYS[1]
local windowSeconds = tonumber(ARGV[1])

local raw = redis.call('GET', key)
if not raw then
    return {0, windowSeconds}
end
local used = tonumber(raw) or 0
local ttl = redis.call('TTL', key)
if ttl < 0 then
    ttl = windowSeconds
end
return {used, ttl}
