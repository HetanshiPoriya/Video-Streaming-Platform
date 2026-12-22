package com.hetanshi.streamtube.api.common;

import com.hetanshi.streamtube.api.config.AuthProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Signs text with the server's secret. Nobody without the secret can create or reverse a signature. */
@Component
public class Signer {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public Signer(AuthProperties auth) {
        this.key = new SecretKeySpec(auth.jwtSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /** @param purpose keeps a signature made for one use from being valid for another */
    public String sign(String purpose, String text) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((purpose + ":" + text).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Takes equally long for every wrong signature, so the time reveals nothing about the right one. */
    public boolean matches(String purpose, String text, String signature) {
        return MessageDigest.isEqual(sign(purpose, text).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
