package com.metatrace.server.security;

import com.metatrace.server.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;

@Service
public class JwtService {
    private final SecurityProperties props;
    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public JwtService(SecurityProperties props) {
        this.props = props;
        byte[] raw = sha256Bytes(props.getJwtSecret());
        this.key = Keys.hmacShaKeyFor(raw);
    }

    public String createAccessToken(User user, String sessionId, String clientType) {
        Instant now = Instant.now();
        Instant exp = now.plus(props.getAccessTokenMinutes(), ChronoUnit.MINUTES);
        return Jwts.builder()
            .issuer(props.getJwtIssuer())
            .audience().add(props.getJwtAudience()).and()
            .subject(String.valueOf(user.getId()))
            .claim("username", user.getUsername())
            .claim("role", user.getRole().getCode())
            .claim("sid", sessionId)
            .claim("client", clientType)
            .issuedAt(Date.from(now))
            .expiration(Date.from(exp))
            .signWith(key)
            .compact();
    }

    public Claims parseAndValidate(String token) {
        return Jwts.parser()
            .verifyWith(key)
            .requireIssuer(props.getJwtIssuer())
            .requireAudience(props.getJwtAudience())
            .build()
            .parseSignedClaims(token)
            .getPayload();
    }

    public String generateRefreshToken() {
        byte[] bytes = new byte[48];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String hashToken(String token) {
        return HexFormat.of().formatHex(sha256Bytes(token));
    }

    private byte[] sha256Bytes(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
