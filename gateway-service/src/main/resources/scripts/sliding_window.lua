-- sliding_window.lua
-- KEYS[1] = rate limit key (e.g. rate_limit:sliding:llm-inference:192.168.1.1)
-- ARGV[1] = capacity (max requests per window)
-- ARGV[2] = window size in seconds
-- ARGV[3] = current timestamp in milliseconds
-- ARGV[4] = unique request ID (UUID)
--
-- Returns: 1 if allowed, 0 if rejected

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local window_ms = tonumber(ARGV[2]) * 1000
local now_ms = tonumber(ARGV[3])
local request_id = ARGV[4]

local window_start = now_ms - window_ms

-- Remove all entries outside the current sliding window
redis.call('ZREMRANGEBYSCORE', key, '-inf', window_start)

-- Count current entries within the window
local current_count = redis.call('ZCARD', key)

if current_count < capacity then
    -- Add this request with score = current timestamp
    redis.call('ZADD', key, now_ms, request_id)
    -- Set key expiry to window size (cleanup safety net)
    redis.call('PEXPIRE', key, window_ms)
    return 1
else
    return 0
end
