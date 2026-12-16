-- 고정 창(fixed window) 요청 수 세기: Valkey 안에서 한 번에 실행되므로 중간에 다른 요청이 끼어들 수 없다
-- KEYS[1] = gateway:rate-limit:{API Key id}
-- ARGV[1] = 창 길이 (밀리초)
-- 반환    = { 이번 요청까지 센 수, 창이 끝날 때까지 남은 밀리초 }

local count = redis.call('INCR', KEYS[1])          -- 없으면 0에서 시작해 1

if count == 1 then
  redis.call('PEXPIRE', KEYS[1], ARGV[1])           -- 창의 첫 요청: 이때부터 창 길이만큼 지나면 키가 사라짐
end

local ttl = redis.call('PTTL', KEYS[1])
if ttl < 0 then
  -- 만료 시각 없이 남은 키(-1): 그대로 두면 영원히 줄지 않아 그 키는 계속 429 → 지금부터 창을 다시 건다
  redis.call('PEXPIRE', KEYS[1], ARGV[1])
  ttl = tonumber(ARGV[1])
end

return { count, ttl }
