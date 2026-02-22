-- fixed_bucket.lua
-- KEYS[1] = rate limit key (e.g. rate_limit:fixed:api-v1:192.168.1.1)
-- ARGV[1] = capacity (max requests per window)
-- ARGV[2] = window size in seconds
--
-- Returns: 1 if allowed, 0 if rejected

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local window = tonumber(ARGV[2])

local current = tonumber(redis.call('GET', key) or "0")

if current == nil then
    current = 0
end

if current < capacity then
    local count = redis.call('INCR', key)
    -- Set expiry only on first request in the window
    if count == 1 then
        redis.call('EXPIRE', key, window)
    end
    return 1
else
    return 0
end
