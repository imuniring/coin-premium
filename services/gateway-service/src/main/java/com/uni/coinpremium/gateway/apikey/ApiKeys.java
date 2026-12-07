package com.uni.coinpremium.gateway.apikey;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * API Key 만들기와 지문(해시) 뜨기.
 *
 * 키 형식: cp_live_ + 무작위 32바이트(Base64 URL, 43자) = 총 51자
 * - 접두어 cp_live_: 사람이 보고 "coin-premium 키"임을 알고, 저장소 비밀값 탐지 도구가 찾기 쉬움
 * - 무작위 32바이트: 경우의 수 2^256 → 찍어 맞히기가 사실상 불가능 → 빠른 SHA-256으로 충분 (bcrypt 불필요)
 *
 * DB에는 원문 대신 hash()의 결과와 prefix()만 저장한다.
 */
public final class ApiKeys {

    static final String KEY_PREFIX = "cp_live_";
    private static final int RANDOM_BYTES = 32;
    private static final int DISPLAY_LENGTH = 16;   // 접두어 8자 + 무작위 앞 8자 (로그·목록 표시용)

    // 접두어 + Base64 URL 문자(영문·숫자·-·_) 43자
    private static final Pattern FORMAT = Pattern.compile("cp_live_[A-Za-z0-9_-]{43}");

    private static final SecureRandom RANDOM = new SecureRandom();   // 예측 불가능한 난수 (Random은 예측 가능해서 안 됨)
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private ApiKeys() {
    }

    /** 새 키를 만든다. 원문은 발급 응답으로 한 번만 보여 주고 어디에도 저장하지 않는다. */
    public static IssuedKey generate() {
        byte[] bytes = new byte[RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        String raw = KEY_PREFIX + ENCODER.encodeToString(bytes);
        return new IssuedKey(raw, prefix(raw), hash(raw));
    }

    /** 키 원문 → SHA-256 지문 (16진수 64자). 같은 키는 항상 같은 지문, 지문으로 원문을 되돌릴 수 없음 */
    public static String hash(String raw) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");   // 호출마다 새로 (스레드 안전하지 않음)
            return HexFormat.of().formatHex(sha256.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256은 모든 JVM에 있어야 함", e);   // 실제로는 일어나지 않음
        }
    }

    /** 사람이 알아볼 앞부분 (예: cp_live_a1b2c3d4). 원문 대신 로그·목록에 쓴다 */
    public static String prefix(String raw) {
        return raw.substring(0, Math.min(DISPLAY_LENGTH, raw.length()));
    }

    /** 형식이 맞는지 (DB를 보기 전에 엉뚱한 값을 걸러냄) */
    public static boolean isWellFormed(String raw) {
        return raw != null && FORMAT.matcher(raw).matches();
    }

    /**
     * 막 만든 키 한 벌
     * @param raw    원문 (응답으로 한 번만 전달, 저장 금지)
     * @param prefix 표시용 앞부분 (저장)
     * @param hash   지문 (저장, 조회 기준)
     */
    public record IssuedKey(String raw, String prefix, String hash) {

        @Override
        public String toString() {
            return "IssuedKey[prefix=" + prefix + "]";   // 실수로 로그에 찍혀도 원문이 남지 않게
        }
    }
}
