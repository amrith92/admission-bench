-- Three integer virtual finish times. All keys are private to a single trace.
-- ARGV = scheduled ns followed by three (interval ns, burst) pairs.
local now = tonumber(ARGV[1])
local old = redis.call('MGET', KEYS[1], KEYS[2], KEYS[3])
local nexts = {}
for i=1,3 do
    local step, burst = tonumber(ARGV[2*i]), tonumber(ARGV[2*i+1])
    local due = math.max(now, tonumber(old[i] or '0'))
    if due - now > step * (burst - 1) then return 0 end
    nexts[i] = string.format('%.0f', due + step)
end
-- Single write so a runtime error during validation cannot leave partial debits.
redis.call('MSET', KEYS[1],nexts[1], KEYS[2],nexts[2], KEYS[3],nexts[3])
return 1
