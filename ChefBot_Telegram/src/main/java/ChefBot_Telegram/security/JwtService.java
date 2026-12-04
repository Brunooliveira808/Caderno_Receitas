package ChefBot_Telegram.security;

import ChefBot_Telegram.model.AppUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.function.Function;

@Service
public class JwtService {

    static final String LEGACY_INSECURE_SECRET = "chefbot_culinario_secret_super_segura_2026_jwt_token_key_123456";
    private static final int MIN_SECRET_BYTES = 32;

    // Chave secreta com pelo menos 256 bits para HMAC-SHA256
    private final SecretKey signingKey;
    private final long expirationMillis;

    public JwtService(String secret, long expirationDays) {
        this(secret, expirationDays, null);
    }

    @Autowired
    public JwtService(
            @Value("${jwt.secret:" + LEGACY_INSECURE_SECRET + "}") String secret,
            @Value("${jwt.expiration-days:30}") long expirationDays,
            Environment environment) {
        boolean isProd = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        if (isProd) {
            validateProductionSecret(secret);
        }
        String effectiveSecret = (secret == null || secret.isBlank()) ? LEGACY_INSECURE_SECRET : secret;
        this.signingKey = Keys.hmacShaKeyFor(effectiveSecret.getBytes(StandardCharsets.UTF_8));
        this.expirationMillis = expirationDays * 24L * 60L * 60L * 1000L;
    }

    private static void validateProductionSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET é obrigatório quando o profile 'prod' está ativo.");
        }
        if (LEGACY_INSECURE_SECRET.equals(secret.trim())) {
            throw new IllegalStateException("JWT_SECRET em produção não pode usar o segredo padrão legado.");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET em produção deve ter pelo menos 32 bytes (256 bits).");
        }
    }

    public String generateToken(AppUser user) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expirationMillis);

        return Jwts.builder()
                .subject(user.getEmail())
                .claim("userId", user.getId())
                .claim("name", user.getName())
                .claim("role", user.getRole())
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(signingKey)
                .compact();
    }

    public String extractEmail(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public Long extractUserId(String token) {
        Claims claims = extractAllClaims(token);
        Object userIdObj = claims.get("userId");
        if (userIdObj instanceof Number num) {
            return num.longValue();
        }
        return null;
    }

    public boolean isTokenValid(String token, AppUser user) {
        final String email = extractEmail(token);
        return (email != null && email.equalsIgnoreCase(user.getEmail()) && !isTokenExpired(token));
    }

    public boolean isTokenExpired(String token) {
        Date expiration = extractClaim(token, Claims::getExpiration);
        return expiration != null && expiration.before(new Date());
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
