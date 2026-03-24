# Security Best Practices

Comprehensive security guide covering OWASP Top 10, secure coding patterns, and production security configurations for Spring Boot applications.

---

## Table of Contents

1. [OWASP Top 10 (2024)](#owasp-top-10-2024)
2. [Input Validation](#input-validation)
3. [CORS Configuration](#cors-configuration)
4. [CSRF Protection](#csrf-protection)
5. [Security Headers](#security-headers)
6. [Secrets Management](#secrets-management)
7. [SQL Injection Prevention](#sql-injection-prevention)
8. [Dependency Security](#dependency-security)
9. [API Security Checklist](#api-security-checklist)

---

## OWASP Top 10 (2024)

### A01:2021 - Broken Access Control

**Risk:** Users acting outside of their intended permissions.

**Spring Boot Mitigations:**

```java
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true, securedEnabled = true)
public class AccessControlConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(auth -> auth
                // Deny by default, explicitly allow
                .requestMatchers("/api/public/**").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/users/{userId}/**")
                    .access(new WebExpressionAuthorizationManager(
                        "hasRole('ADMIN') or #userId == authentication.principal.id"))
                // CRITICAL: Deny all unmatched - fail closed
                .anyRequest().denyAll()
            )
            .build();
    }
}

/**
 * Object-level authorization - prevent IDOR vulnerabilities.
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;

    @PreAuthorize("hasRole('ADMIN') or @authz.isOrderOwner(#orderId)")
    public Order getOrder(Long orderId) {
        return orderRepository.findById(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));
    }

    /**
     * Never trust client-provided user ID.
     */
    @Transactional
    public Order createOrder(OrderRequest request, Authentication auth) {
        CustomUserDetails user = (CustomUserDetails) auth.getPrincipal();

        Order order = Order.builder()
            // Use authenticated user ID, not request.getUserId()
            .userId(user.getId())
            .tenantId(user.getTenantId())
            .items(request.getItems())
            .build();

        return orderRepository.save(order);
    }
}

@Component("authz")
@RequiredArgsConstructor
public class AuthorizationHelper {

    private final OrderRepository orderRepository;

    public boolean isOrderOwner(Long orderId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return false;

        CustomUserDetails user = (CustomUserDetails) auth.getPrincipal();
        return orderRepository.findById(orderId)
            .map(order -> order.getUserId().equals(user.getId()))
            .orElse(false);
    }
}
```

**Checklist:**
- [ ] Default deny policy implemented
- [ ] Object-level authorization on every data access
- [ ] Disable directory listing
- [ ] Rate limit API access
- [ ] Log access control failures
- [ ] Invalidate sessions on logout/password change

---

### A02:2021 - Cryptographic Failures

**Risk:** Exposure of sensitive data due to weak cryptography.

**Spring Boot Mitigations:**

```java
/**
 * Secure password storage with BCrypt.
 */
@Configuration
public class PasswordConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        // BCrypt with work factor 12 (2^12 = 4096 iterations)
        // Increases computation time, slows brute force
        return new BCryptPasswordEncoder(12);
    }
}

/**
 * Encryption service for sensitive data at rest.
 */
@Service
public class EncryptionService {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH = 128;
    private static final int GCM_IV_LENGTH = 12;

    private final SecretKey secretKey;

    public EncryptionService(@Value("${encryption.key}") String base64Key) {
        byte[] keyBytes = Base64.getDecoder().decode(base64Key);
        this.secretKey = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String plaintext) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(ALGORITHM);
        byte[] iv = generateSecureRandom(GCM_IV_LENGTH);

        GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, spec);

        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        // Prepend IV to ciphertext
        byte[] combined = new byte[iv.length + ciphertext.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);

        return Base64.getEncoder().encodeToString(combined);
    }

    public String decrypt(String encrypted) throws GeneralSecurityException {
        byte[] combined = Base64.getDecoder().decode(encrypted);

        byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_LENGTH);
        byte[] ciphertext = Arrays.copyOfRange(combined, GCM_IV_LENGTH, combined.length);

        Cipher cipher = Cipher.getInstance(ALGORITHM);
        GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec);

        byte[] plaintext = cipher.doFinal(ciphertext);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    private byte[] generateSecureRandom(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}

/**
 * JPA converter for encrypted fields.
 */
@Converter
@RequiredArgsConstructor
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final EncryptionService encryptionService;

    @Override
    public String convertToDatabaseColumn(String attribute) {
        if (attribute == null) return null;
        try {
            return encryptionService.encrypt(attribute);
        } catch (GeneralSecurityException e) {
            throw new RuntimeException("Encryption failed", e);
        }
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        if (dbData == null) return null;
        try {
            return encryptionService.decrypt(dbData);
        } catch (GeneralSecurityException e) {
            throw new RuntimeException("Decryption failed", e);
        }
    }
}

/**
 * Entity with encrypted field.
 */
@Entity
public class Customer {
    @Id
    private Long id;

    private String name;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "ssn_encrypted")
    private String ssn;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "credit_card_encrypted")
    private String creditCard;
}
```

**TLS Configuration:**

```yaml
# application.yml
server:
  port: 8443
  ssl:
    enabled: true
    protocol: TLS
    enabled-protocols: TLSv1.3,TLSv1.2
    ciphers:
      - TLS_AES_256_GCM_SHA384
      - TLS_AES_128_GCM_SHA256
      - TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384
      - TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256
    key-store: classpath:keystore.p12
    key-store-password: ${SSL_KEYSTORE_PASSWORD}
    key-store-type: PKCS12
```

---

### A03:2021 - Injection

**Risk:** Untrusted data interpreted as commands.

#### SQL Injection Prevention

```java
/**
 * SAFE: Using JPA named parameters.
 */
@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    // Named parameter - safe
    @Query("SELECT u FROM User u WHERE u.email = :email")
    Optional<User> findByEmail(@Param("email") String email);

    // Derived query - safe
    List<User> findByStatusAndCreatedAtAfter(UserStatus status, LocalDateTime date);
}

/**
 * UNSAFE: String concatenation - NEVER DO THIS.
 */
// VULNERABLE - DO NOT USE
@Query("SELECT u FROM User u WHERE u.name = '" + name + "'") // SQL INJECTION!

/**
 * SAFE: JPA Criteria API for dynamic queries.
 */
@Repository
@RequiredArgsConstructor
public class UserSearchRepository {

    private final EntityManager entityManager;

    public List<User> search(UserSearchCriteria criteria) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<User> query = cb.createQuery(User.class);
        Root<User> user = query.from(User.class);

        List<Predicate> predicates = new ArrayList<>();

        if (criteria.getName() != null) {
            predicates.add(cb.like(
                cb.lower(user.get("name")),
                "%" + criteria.getName().toLowerCase() + "%"
            ));
        }

        if (criteria.getStatus() != null) {
            predicates.add(cb.equal(user.get("status"), criteria.getStatus()));
        }

        query.where(predicates.toArray(new Predicate[0]));
        return entityManager.createQuery(query).getResultList();
    }
}

/**
 * SAFE: MyBatis with parameterized queries.
 */
// UserMapper.xml
// <select id="findByEmail" resultType="User">
//     SELECT * FROM users WHERE email = #{email}
// </select>
//
// UNSAFE - NEVER use ${} for user input:
// WHERE name = '${name}'  -- VULNERABLE!
```

#### NoSQL Injection (MongoDB)

```java
/**
 * UNSAFE: String concatenation in MongoDB queries.
 */
// VULNERABLE - DO NOT USE
String query = "{ 'username': '" + username + "' }";

/**
 * SAFE: Using Spring Data MongoDB.
 */
@Repository
public interface UserRepository extends MongoRepository<User, String> {
    Optional<User> findByUsername(String username);
}

/**
 * SAFE: Using Criteria.
 */
@Service
@RequiredArgsConstructor
public class UserSearchService {

    private final MongoTemplate mongoTemplate;

    public List<User> search(String username, String role) {
        Criteria criteria = new Criteria();

        if (username != null) {
            criteria.and("username").is(username);
        }
        if (role != null) {
            criteria.and("role").is(role);
        }

        Query query = new Query(criteria);
        return mongoTemplate.find(query, User.class);
    }
}
```

#### OS Command Injection

```java
/**
 * UNSAFE: Direct command execution with user input.
 */
// VULNERABLE - DO NOT USE
Runtime.getRuntime().exec("ping " + userInput);

/**
 * SAFE: Use ProcessBuilder with argument array.
 */
@Service
public class CommandService {

    public String executeCommand(String host) throws IOException {
        // Validate input strictly
        if (!isValidHostname(host)) {
            throw new IllegalArgumentException("Invalid hostname");
        }

        // Use argument array - prevents injection
        ProcessBuilder pb = new ProcessBuilder("ping", "-c", "4", host);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        return new String(process.getInputStream().readAllBytes());
    }

    private boolean isValidHostname(String host) {
        // Strict whitelist validation
        return host.matches("^[a-zA-Z0-9][a-zA-Z0-9.-]*[a-zA-Z0-9]$") &&
               host.length() <= 253;
    }
}
```

#### LDAP Injection

```java
/**
 * SAFE: Use Spring LDAP with proper escaping.
 */
@Service
@RequiredArgsConstructor
public class LdapUserService {

    private final LdapTemplate ldapTemplate;

    public User findByUsername(String username) {
        // LdapQueryBuilder handles escaping
        return ldapTemplate.findOne(
            LdapQueryBuilder.query()
                .where("uid").is(username),  // Automatically escaped
            User.class
        );
    }

    /**
     * Manual escaping if needed.
     */
    public String escapeForLdap(String input) {
        return LdapEncoder.filterEncode(input);
    }
}
```

---

### A04:2021 - Insecure Design

**Risk:** Missing or ineffective security controls.

```java
/**
 * Secure design: Rate limiting for sensitive operations.
 */
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final RateLimiterService rateLimiterService;

    @Around("@annotation(rateLimited)")
    public Object rateLimit(ProceedingJoinPoint joinPoint, RateLimited rateLimited)
            throws Throwable {

        String key = resolveKey(joinPoint, rateLimited);

        if (!rateLimiterService.tryAcquire(key, rateLimited.requests(),
                                           rateLimited.duration())) {
            throw new RateLimitExceededException(
                "Rate limit exceeded. Try again in " + rateLimited.duration() + " seconds.");
        }

        return joinPoint.proceed();
    }
}

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimited {
    int requests() default 10;
    int duration() default 60; // seconds
    String key() default "";
}

/**
 * Secure design: Account lockout after failed attempts.
 */
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    private static final int MAX_ATTEMPTS = 5;
    private static final Duration LOCKOUT_DURATION = Duration.ofMinutes(15);

    private final Cache<String, Integer> attemptsCache;

    public void loginSucceeded(String username) {
        attemptsCache.invalidate(username);
    }

    public void loginFailed(String username) {
        int attempts = attemptsCache.get(username, k -> 0) + 1;
        attemptsCache.put(username, attempts);
    }

    public boolean isBlocked(String username) {
        Integer attempts = attemptsCache.getIfPresent(username);
        return attempts != null && attempts >= MAX_ATTEMPTS;
    }

    @EventListener
    public void onAuthenticationFailure(AuthenticationFailureBadCredentialsEvent event) {
        String username = event.getAuthentication().getName();
        loginFailed(username);
    }
}

/**
 * Secure design: Business logic limits.
 */
@Service
public class TransferService {

    private static final BigDecimal DAILY_LIMIT = new BigDecimal("10000.00");

    @Transactional
    public Transfer createTransfer(TransferRequest request, User user) {
        // Validate daily limit
        BigDecimal todayTotal = transferRepository.sumByUserAndDateRange(
            user.getId(),
            LocalDate.now().atStartOfDay(),
            LocalDate.now().plusDays(1).atStartOfDay()
        );

        if (todayTotal.add(request.getAmount()).compareTo(DAILY_LIMIT) > 0) {
            throw new BusinessException("DAILY_LIMIT_EXCEEDED",
                "Daily transfer limit of " + DAILY_LIMIT + " exceeded");
        }

        // Require additional verification for large amounts
        if (request.getAmount().compareTo(new BigDecimal("5000")) > 0) {
            if (!request.hasSecondFactorVerification()) {
                throw new SecurityException("2FA_REQUIRED",
                    "Two-factor authentication required for large transfers");
            }
        }

        return processTransfer(request, user);
    }
}
```

---

### A05:2021 - Security Misconfiguration

```java
/**
 * Production-ready security configuration.
 */
@Configuration
@EnableWebSecurity
@Profile("!test")
public class ProductionSecurityConfig {

    @Bean
    public SecurityFilterChain productionSecurityFilterChain(HttpSecurity http)
            throws Exception {
        return http
            // Disable unused features
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)

            // CSRF for stateful apps, disable for pure APIs
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .ignoringRequestMatchers("/api/webhooks/**")
            )

            // Security headers
            .headers(headers -> headers
                .frameOptions(frame -> frame.deny())
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives("default-src 'self'; script-src 'self'; " +
                                     "style-src 'self' 'unsafe-inline'; " +
                                     "img-src 'self' data:;"))
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31536000))
            )

            // Session management
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )

            .build();
    }
}

/**
 * Disable Spring Boot Actuator sensitive endpoints.
 */
// application-prod.yml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus
  endpoint:
    health:
      show-details: when_authorized
    env:
      enabled: false
    beans:
      enabled: false
    configprops:
      enabled: false

/**
 * Error handling - never expose stack traces.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(Exception ex,
            HttpServletRequest request) {

        // Log full details server-side
        log.error("Unhandled exception: {}", ex.getMessage(), ex);

        // Return generic message to client
        ErrorResponse response = ErrorResponse.builder()
            .errorCode("INTERNAL_ERROR")
            .message("An unexpected error occurred")
            .path(request.getRequestURI())
            .timestamp(Instant.now())
            .build();

        // NEVER include:
        // - Stack traces
        // - Internal implementation details
        // - Database error messages
        // - File paths

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
    }
}
```

---

### A06:2021 - Vulnerable and Outdated Components

See [Dependency Security](#dependency-security) section.

---

### A07:2021 - Identification and Authentication Failures

```java
/**
 * Secure session configuration.
 */
@Configuration
public class SessionSecurityConfig {

    @Bean
    public ServletContextInitializer servletContextInitializer() {
        return servletContext -> {
            SessionCookieConfig sessionCookie = servletContext.getSessionCookieConfig();
            sessionCookie.setHttpOnly(true);
            sessionCookie.setSecure(true);
            sessionCookie.setMaxAge(3600); // 1 hour
            sessionCookie.setAttribute("SameSite", "Strict");
        };
    }
}

/**
 * Password policy enforcement.
 */
@Service
public class PasswordPolicyService {

    private static final int MIN_LENGTH = 12;
    private static final int MAX_LENGTH = 128;

    public List<String> validatePassword(String password, User user) {
        List<String> violations = new ArrayList<>();

        if (password.length() < MIN_LENGTH) {
            violations.add("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            violations.add("Password must not exceed " + MAX_LENGTH + " characters");
        }
        if (!password.matches(".*[A-Z].*")) {
            violations.add("Password must contain at least one uppercase letter");
        }
        if (!password.matches(".*[a-z].*")) {
            violations.add("Password must contain at least one lowercase letter");
        }
        if (!password.matches(".*\\d.*")) {
            violations.add("Password must contain at least one digit");
        }
        if (!password.matches(".*[!@#$%^&*(),.?\":{}|<>].*")) {
            violations.add("Password must contain at least one special character");
        }

        // Check against common passwords
        if (isCommonPassword(password)) {
            violations.add("Password is too common");
        }

        // Check similarity to user info
        if (isSimilarToUserInfo(password, user)) {
            violations.add("Password cannot be similar to your name or email");
        }

        return violations;
    }

    /**
     * Check password breach using k-anonymity (Have I Been Pwned API).
     */
    public boolean isPasswordBreached(String password) {
        try {
            String sha1 = DigestUtils.sha1Hex(password).toUpperCase();
            String prefix = sha1.substring(0, 5);
            String suffix = sha1.substring(5);

            // Query HIBP API with prefix only (k-anonymity)
            String response = webClient.get()
                .uri("https://api.pwnedpasswords.com/range/" + prefix)
                .retrieve()
                .bodyToMono(String.class)
                .block();

            return response != null && response.contains(suffix);
        } catch (Exception e) {
            log.warn("Failed to check password breach status", e);
            return false; // Fail open, but log
        }
    }
}

/**
 * Secure password reset flow.
 */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final Duration TOKEN_VALIDITY = Duration.ofHours(1);

    private final PasswordResetTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;

    @Transactional
    public void initiatePasswordReset(String email) {
        // Always return same response to prevent user enumeration
        userRepository.findByEmail(email).ifPresent(user -> {
            // Invalidate existing tokens
            tokenRepository.deleteByUserId(user.getId());

            // Generate cryptographically secure token
            String token = generateSecureToken();

            PasswordResetToken resetToken = PasswordResetToken.builder()
                .token(passwordEncoder.encode(token)) // Store hashed
                .userId(user.getId())
                .expiresAt(Instant.now().plus(TOKEN_VALIDITY))
                .build();

            tokenRepository.save(resetToken);

            // Send email with plain token
            emailService.sendPasswordResetEmail(user.getEmail(), token);
        });

        // Slight delay to prevent timing attacks
        sleep(randomDelay(100, 200));
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        List<PasswordResetToken> activeTokens = tokenRepository
            .findByExpiresAtAfter(Instant.now());

        // Find matching token (constant-time comparison)
        PasswordResetToken matchedToken = activeTokens.stream()
            .filter(t -> passwordEncoder.matches(token, t.getToken()))
            .findFirst()
            .orElseThrow(() -> new InvalidTokenException("Invalid or expired token"));

        User user = userRepository.findById(matchedToken.getUserId())
            .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // Update password
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);

        // Invalidate token
        tokenRepository.delete(matchedToken);

        // Invalidate all sessions
        sessionService.invalidateAllSessions(user.getId());
    }

    private String generateSecureToken() {
        byte[] randomBytes = new byte[32];
        new SecureRandom().nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }
}
```

---

### A08:2021 - Software and Data Integrity Failures

```java
/**
 * Verify integrity of uploaded files.
 */
@Service
public class FileIntegrityService {

    /**
     * Validate file upload with multiple checks.
     */
    public void validateUpload(MultipartFile file, String expectedChecksum) {
        // 1. Size limit
        if (file.getSize() > 10 * 1024 * 1024) { // 10MB
            throw new ValidationException("File too large");
        }

        // 2. Content type validation (not just extension)
        String detectedType = detectContentType(file);
        if (!isAllowedContentType(detectedType)) {
            throw new ValidationException("File type not allowed: " + detectedType);
        }

        // 3. Checksum verification if provided
        if (expectedChecksum != null) {
            String actualChecksum = calculateSha256(file);
            if (!MessageDigest.isEqual(
                    expectedChecksum.getBytes(), actualChecksum.getBytes())) {
                throw new IntegrityException("Checksum mismatch");
            }
        }

        // 4. Scan for malware (if applicable)
        malwareScanService.scan(file);
    }

    private String detectContentType(MultipartFile file) {
        try {
            Tika tika = new Tika();
            return tika.detect(file.getInputStream());
        } catch (IOException e) {
            throw new RuntimeException("Failed to detect content type", e);
        }
    }
}

/**
 * Secure deserialization configuration.
 */
@Configuration
public class JacksonSecurityConfig {

    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();

        // Disable default typing - prevents polymorphic deserialization attacks
        mapper.deactivateDefaultTyping();

        // Fail on unknown properties
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

        // Disable auto-detection of creators/setters
        mapper.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE);
        mapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);

        return mapper;
    }
}

/**
 * Secure CI/CD - verify dependency signatures.
 */
// pom.xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-gpg-plugin</artifactId>
    <version>3.1.0</version>
    <executions>
        <execution>
            <id>verify-signatures</id>
            <phase>verify</phase>
            <goals>
                <goal>verify</goal>
            </goals>
        </execution>
    </executions>
</plugin>
```

---

### A09:2021 - Security Logging and Monitoring Failures

```java
/**
 * Comprehensive security event logging.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SecurityEventLogger {

    private final ObjectMapper objectMapper;

    /**
     * Log authentication events.
     */
    @EventListener
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
        String username = event.getAuthentication().getName();
        log.info("AUTH_SUCCESS: user={}, ip={}, userAgent={}",
            username,
            getCurrentIp(),
            getCurrentUserAgent());
    }

    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        String username = event.getAuthentication().getName();
        String reason = event.getException().getClass().getSimpleName();

        log.warn("AUTH_FAILURE: user={}, reason={}, ip={}, userAgent={}",
            username,
            reason,
            getCurrentIp(),
            getCurrentUserAgent());
    }

    /**
     * Log authorization failures.
     */
    @EventListener
    public void onAccessDenied(AuthorizationDeniedEvent event) {
        Authentication auth = event.getAuthentication();
        log.warn("ACCESS_DENIED: user={}, resource={}, ip={}",
            auth != null ? auth.getName() : "anonymous",
            event.getSource(),
            getCurrentIp());
    }

    /**
     * Log sensitive operations.
     */
    public void logSensitiveOperation(String operation, String userId,
                                       String resourceType, String resourceId,
                                       Map<String, Object> details) {
        SecurityAuditEvent event = SecurityAuditEvent.builder()
            .timestamp(Instant.now())
            .operation(operation)
            .userId(userId)
            .resourceType(resourceType)
            .resourceId(resourceId)
            .ipAddress(getCurrentIp())
            .userAgent(getCurrentUserAgent())
            .details(details)
            .build();

        log.info("SECURITY_AUDIT: {}", toJson(event));
    }
}

/**
 * Structured logging configuration.
 */
// logback-spring.xml
<configuration>
    <appender name="JSON" class="ch.qos.logback.core.ConsoleAppender">
        <encoder class="net.logstash.logback.encoder.LogstashEncoder">
            <includeMdcKeyName>userId</includeMdcKeyName>
            <includeMdcKeyName>requestId</includeMdcKeyName>
            <includeMdcKeyName>tenantId</includeMdcKeyName>
        </encoder>
    </appender>

    <logger name="com.example.security" level="INFO" additivity="false">
        <appender-ref ref="JSON"/>
    </logger>
</configuration>

/**
 * MDC context for request tracing.
 */
@Component
public class SecurityContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        try {
            MDC.put("requestId", UUID.randomUUID().toString());
            MDC.put("clientIp", getClientIp(request));

            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                MDC.put("userId", auth.getName());
            }

            filterChain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }
}
```

---

### A10:2021 - Server-Side Request Forgery (SSRF)

```java
/**
 * SSRF prevention: Validate and restrict outbound requests.
 */
@Service
public class SafeHttpClient {

    private static final Set<String> ALLOWED_HOSTS = Set.of(
        "api.trusted-service.com",
        "cdn.example.com"
    );

    private static final Set<String> BLOCKED_SCHEMES = Set.of(
        "file", "ftp", "gopher", "data"
    );

    private final WebClient webClient;

    /**
     * Make HTTP request with SSRF protections.
     */
    public Mono<String> fetch(String url) {
        URI uri = parseAndValidateUrl(url);

        return webClient.get()
            .uri(uri)
            .retrieve()
            .bodyToMono(String.class);
    }

    private URI parseAndValidateUrl(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new ValidationException("Invalid URL");
        }

        // Check scheme
        String scheme = uri.getScheme();
        if (scheme == null || BLOCKED_SCHEMES.contains(scheme.toLowerCase())) {
            throw new SecurityException("URL scheme not allowed: " + scheme);
        }

        // Check host
        String host = uri.getHost();
        if (host == null) {
            throw new ValidationException("URL must have a host");
        }

        // Block private IP ranges
        if (isPrivateIp(host)) {
            throw new SecurityException("Private IP addresses not allowed");
        }

        // Whitelist approach (recommended)
        if (!ALLOWED_HOSTS.contains(host.toLowerCase())) {
            throw new SecurityException("Host not in allowed list: " + host);
        }

        return uri;
    }

    private boolean isPrivateIp(String host) {
        try {
            InetAddress address = InetAddress.getByName(host);

            return address.isLoopbackAddress() ||
                   address.isLinkLocalAddress() ||
                   address.isSiteLocalAddress() ||
                   address.isAnyLocalAddress() ||
                   isInPrivateRange(address);

        } catch (UnknownHostException e) {
            // If we can't resolve, block it
            return true;
        }
    }

    private boolean isInPrivateRange(InetAddress address) {
        byte[] addr = address.getAddress();

        // 10.0.0.0/8
        if (addr[0] == 10) return true;

        // 172.16.0.0/12
        if (addr[0] == (byte) 172 && (addr[1] & 0xF0) == 16) return true;

        // 192.168.0.0/16
        if (addr[0] == (byte) 192 && addr[1] == (byte) 168) return true;

        // 169.254.0.0/16 (link-local)
        if (addr[0] == (byte) 169 && addr[1] == (byte) 254) return true;

        // 127.0.0.0/8
        if (addr[0] == 127) return true;

        return false;
    }
}
```

---

## Input Validation

### Bean Validation with Custom Validators

```java
/**
 * Request DTO with comprehensive validation.
 */
@Data
public class UserRegistrationRequest {

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    @Size(max = 255, message = "Email too long")
    private String email;

    @NotBlank(message = "Password is required")
    @Size(min = 12, max = 128, message = "Password must be 12-128 characters")
    @StrongPassword
    private String password;

    @NotBlank(message = "Name is required")
    @Size(min = 1, max = 100, message = "Name must be 1-100 characters")
    @SafeText
    private String name;

    @Pattern(regexp = "^\\+?[1-9]\\d{1,14}$", message = "Invalid phone number")
    private String phone;

    @Past(message = "Birth date must be in the past")
    @MinAge(18)
    private LocalDate birthDate;
}

/**
 * Custom validator for strong passwords.
 */
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {
    String message() default "Password does not meet security requirements";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}

public class StrongPasswordValidator implements ConstraintValidator<StrongPassword, String> {

    @Override
    public boolean isValid(String password, ConstraintValidatorContext context) {
        if (password == null) return true; // Let @NotBlank handle null

        boolean hasUpper = password.matches(".*[A-Z].*");
        boolean hasLower = password.matches(".*[a-z].*");
        boolean hasDigit = password.matches(".*\\d.*");
        boolean hasSpecial = password.matches(".*[!@#$%^&*(),.?\":{}|<>].*");

        if (!hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(
                "Password must contain uppercase, lowercase, digit, and special character"
            ).addConstraintViolation();
            return false;
        }

        return true;
    }
}

/**
 * Custom validator for safe text (prevent XSS in stored data).
 */
@Constraint(validatedBy = SafeTextValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface SafeText {
    String message() default "Text contains invalid characters";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
    boolean allowHtml() default false;
}

public class SafeTextValidator implements ConstraintValidator<SafeText, String> {

    private boolean allowHtml;

    @Override
    public void initialize(SafeText constraintAnnotation) {
        this.allowHtml = constraintAnnotation.allowHtml();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) return true;

        if (!allowHtml) {
            // Check for HTML/script tags
            if (value.matches(".*<[^>]+>.*")) {
                return false;
            }
        }

        // Check for control characters
        if (value.matches(".*[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F].*")) {
            return false;
        }

        return true;
    }
}

/**
 * Input sanitization service.
 */
@Service
public class InputSanitizer {

    private final PolicyFactory htmlPolicy = new HtmlPolicyBuilder()
        .allowElements("p", "b", "i", "em", "strong", "a", "ul", "ol", "li")
        .allowUrlProtocols("https")
        .allowAttributes("href").onElements("a")
        .requireRelNofollowOnLinks()
        .toFactory();

    /**
     * Sanitize HTML content (for rich text fields).
     */
    public String sanitizeHtml(String html) {
        if (html == null) return null;
        return htmlPolicy.sanitize(html);
    }

    /**
     * Strip all HTML tags.
     */
    public String stripHtml(String input) {
        if (input == null) return null;
        return Jsoup.clean(input, Safelist.none());
    }

    /**
     * Escape for HTML output.
     */
    public String escapeHtml(String input) {
        if (input == null) return null;
        return StringEscapeUtils.escapeHtml4(input);
    }
}
```

---

## CORS Configuration

```java
/**
 * Production-ready CORS configuration.
 */
@Configuration
public class CorsConfig {

    @Value("${app.cors.allowed-origins}")
    private List<String> allowedOrigins;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        // NEVER use "*" in production with credentials
        // configuration.setAllowedOrigins(List.of("*")); // WRONG!

        // Specify exact origins
        configuration.setAllowedOrigins(allowedOrigins);

        // Or use pattern matching for subdomains
        configuration.setAllowedOriginPatterns(List.of(
            "https://*.example.com",
            "https://app.example.com"
        ));

        // Specify exact methods
        configuration.setAllowedMethods(List.of(
            "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"
        ));

        // Specify allowed headers
        configuration.setAllowedHeaders(List.of(
            "Authorization",
            "Content-Type",
            "X-Requested-With",
            "Accept",
            "Origin",
            "X-CSRF-Token"
        ));

        // Headers exposed to JavaScript
        configuration.setExposedHeaders(List.of(
            "X-Token-Expired",
            "X-RateLimit-Remaining",
            "X-RateLimit-Reset"
        ));

        // Allow credentials (cookies, authorization headers)
        configuration.setAllowCredentials(true);

        // Preflight cache duration
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);

        return source;
    }
}

// application.yml
app:
  cors:
    allowed-origins:
      - https://app.example.com
      - https://admin.example.com
```

---

## CSRF Protection

```java
/**
 * CSRF configuration for different scenarios.
 */
@Configuration
@EnableWebSecurity
public class CsrfConfig {

    /**
     * Stateful application with sessions.
     */
    @Bean
    @Profile("web")
    public SecurityFilterChain webSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(csrf -> csrf
                // Use cookie-based token for SPA compatibility
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                // Configure token request handler for SPAs
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                // Exempt webhooks and public APIs
                .ignoringRequestMatchers(
                    "/api/webhooks/**",
                    "/api/public/**"
                )
            )
            .build();
    }

    /**
     * Stateless API (JWT-based) - CSRF not needed.
     */
    @Bean
    @Profile("api")
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .build();
    }
}

/**
 * SPA-compatible CSRF token handler.
 */
public class SpaCsrfTokenRequestHandler extends CsrfTokenRequestAttributeHandler {

    private final CsrfTokenRequestHandler delegate = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       Supplier<CsrfToken> csrfToken) {
        // Always defer loading
        delegate.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        // Check header first (for AJAX), then parameter
        String headerToken = request.getHeader(csrfToken.getHeaderName());
        if (StringUtils.hasText(headerToken)) {
            return super.resolveCsrfTokenValue(request, csrfToken);
        }
        return delegate.resolveCsrfTokenValue(request, csrfToken);
    }
}

/**
 * Controller to provide CSRF token to SPA.
 */
@RestController
@RequestMapping("/api/csrf")
public class CsrfController {

    @GetMapping
    public CsrfToken csrf(CsrfToken csrfToken) {
        return csrfToken;
    }
}
```

---

## Security Headers

```java
/**
 * Comprehensive security headers configuration.
 */
@Configuration
@EnableWebSecurity
public class SecurityHeadersConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .headers(headers -> headers
                // Prevent clickjacking
                .frameOptions(frame -> frame.deny())

                // Content Security Policy
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives(buildCspPolicy()))

                // Strict Transport Security (HSTS)
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31536000) // 1 year
                    .preload(true))

                // Prevent MIME type sniffing
                .contentTypeOptions(Customizer.withDefaults())

                // Referrer Policy
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))

                // Permissions Policy (Feature Policy replacement)
                .permissionsPolicy(permissions -> permissions
                    .policy("geolocation=(), microphone=(), camera=()"))

                // Cross-Origin policies
                .crossOriginEmbedderPolicy(coep -> coep
                    .policy(CrossOriginEmbedderPolicyHeaderWriter.CrossOriginEmbedderPolicy.REQUIRE_CORP))
                .crossOriginOpenerPolicy(coop -> coop
                    .policy(CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy.SAME_ORIGIN))
                .crossOriginResourcePolicy(corp -> corp
                    .policy(CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy.SAME_ORIGIN))
            )
            .build();
    }

    private String buildCspPolicy() {
        return String.join("; ",
            "default-src 'self'",
            "script-src 'self' 'nonce-{random}' https://cdn.example.com",
            "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
            "img-src 'self' data: https:",
            "font-src 'self' https://fonts.gstatic.com",
            "connect-src 'self' https://api.example.com",
            "frame-ancestors 'none'",
            "form-action 'self'",
            "base-uri 'self'",
            "object-src 'none'",
            "upgrade-insecure-requests"
        );
    }
}

/**
 * Additional security headers via filter.
 */
@Component
public class AdditionalSecurityHeadersFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        // Cache-Control for sensitive pages
        if (isSensitivePage(request.getRequestURI())) {
            response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
            response.setHeader("Pragma", "no-cache");
            response.setHeader("Expires", "0");
        }

        // Clear site data on logout
        if (request.getRequestURI().equals("/logout")) {
            response.setHeader("Clear-Site-Data", "\"cache\", \"cookies\", \"storage\"");
        }

        filterChain.doFilter(request, response);
    }

    private boolean isSensitivePage(String uri) {
        return uri.startsWith("/api/users/") ||
               uri.startsWith("/api/payments/") ||
               uri.startsWith("/api/admin/");
    }
}
```

---

## Secrets Management

### HashiCorp Vault Integration

```java
// pom.xml
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-vault-config</artifactId>
</dependency>

// bootstrap.yml
spring:
  cloud:
    vault:
      uri: https://vault.example.com:8200
      authentication: KUBERNETES
      kubernetes:
        role: my-app-role
        kubernetes-path: kubernetes
        service-account-token-file: /var/run/secrets/kubernetes.io/serviceaccount/token
      kv:
        enabled: true
        backend: secret
        profile-separator: /
        default-context: my-app
```

```java
/**
 * Vault-backed secret service.
 */
@Service
@RequiredArgsConstructor
public class VaultSecretService {

    private final VaultTemplate vaultTemplate;

    public String getSecret(String path, String key) {
        VaultResponse response = vaultTemplate.read(path);
        if (response != null && response.getData() != null) {
            return (String) response.getData().get(key);
        }
        throw new SecretNotFoundException("Secret not found: " + path + "/" + key);
    }

    public void rotateSecret(String path, String key, String newValue) {
        Map<String, Object> data = new HashMap<>();
        data.put(key, newValue);
        vaultTemplate.write(path, data);
    }
}
```

### AWS Secrets Manager Integration

```java
// pom.xml
<dependency>
    <groupId>software.amazon.awssdk</groupId>
    <artifactId>secretsmanager</artifactId>
</dependency>

@Configuration
public class AwsSecretsConfig {

    @Bean
    public SecretsManagerClient secretsManagerClient() {
        return SecretsManagerClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .credentialsProvider(DefaultCredentialsProvider.create())
            .build();
    }
}

@Service
@RequiredArgsConstructor
public class AwsSecretService {

    private final SecretsManagerClient secretsManager;
    private final ObjectMapper objectMapper;

    @Cacheable(value = "secrets", key = "#secretName")
    public Map<String, String> getSecret(String secretName) {
        GetSecretValueRequest request = GetSecretValueRequest.builder()
            .secretId(secretName)
            .build();

        GetSecretValueResponse response = secretsManager.getSecretValue(request);
        String secretString = response.secretString();

        try {
            return objectMapper.readValue(secretString,
                new TypeReference<Map<String, String>>() {});
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to parse secret", e);
        }
    }

    public String getDatabasePassword() {
        Map<String, String> dbSecret = getSecret("prod/myapp/database");
        return dbSecret.get("password");
    }
}
```

### Environment Variable Security

```java
/**
 * Secure handling of environment variables.
 */
@Configuration
@ConfigurationProperties(prefix = "app.secrets")
@Validated
public class SecretsProperties {

    @NotBlank
    private String databasePassword;

    @NotBlank
    private String jwtSecret;

    @NotBlank
    private String encryptionKey;

    // DO NOT expose secrets in logs or endpoints
    @Override
    public String toString() {
        return "SecretsProperties[REDACTED]";
    }
}

// application.yml - use environment variables
app:
  secrets:
    database-password: ${DB_PASSWORD}
    jwt-secret: ${JWT_SECRET}
    encryption-key: ${ENCRYPTION_KEY}

/**
 * Prevent secrets from appearing in actuator endpoints.
 */
// application.yml
management:
  endpoint:
    env:
      keys-to-sanitize:
        - password
        - secret
        - key
        - token
        - credential
        - api-key
```

---

## SQL Injection Prevention

### JPA/Hibernate Best Practices

```java
/**
 * SAFE: Spring Data JPA with derived queries.
 */
@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    // Safe - parameter binding
    List<Order> findByStatusAndCustomerId(OrderStatus status, Long customerId);

    // Safe - JPQL with named parameters
    @Query("SELECT o FROM Order o WHERE o.customer.email = :email AND o.status = :status")
    List<Order> findByCustomerEmailAndStatus(
        @Param("email") String email,
        @Param("status") OrderStatus status);

    // Safe - native query with parameters
    @Query(value = "SELECT * FROM orders WHERE total_amount > :amount", nativeQuery = true)
    List<Order> findExpensiveOrders(@Param("amount") BigDecimal amount);
}

/**
 * SAFE: Criteria API for dynamic queries.
 */
@Service
@RequiredArgsConstructor
public class OrderSearchService {

    private final EntityManager entityManager;

    public List<Order> search(OrderSearchCriteria criteria) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Order> query = cb.createQuery(Order.class);
        Root<Order> order = query.from(Order.class);

        List<Predicate> predicates = new ArrayList<>();

        // All conditions use type-safe criteria - immune to injection
        if (criteria.getStatus() != null) {
            predicates.add(cb.equal(order.get("status"), criteria.getStatus()));
        }

        if (criteria.getMinAmount() != null) {
            predicates.add(cb.ge(order.get("totalAmount"), criteria.getMinAmount()));
        }

        if (criteria.getCustomerName() != null) {
            predicates.add(cb.like(
                cb.lower(order.get("customer").get("name")),
                "%" + criteria.getCustomerName().toLowerCase() + "%"
            ));
        }

        query.where(predicates.toArray(new Predicate[0]));
        return entityManager.createQuery(query).getResultList();
    }
}
```

### MyBatis Best Practices

```xml
<!-- SAFE: Using #{} for parameter binding -->
<select id="findByEmail" resultType="User">
    SELECT * FROM users WHERE email = #{email}
</select>

<!-- SAFE: List parameter -->
<select id="findByIds" resultType="User">
    SELECT * FROM users WHERE id IN
    <foreach item="id" collection="ids" open="(" separator="," close=")">
        #{id}
    </foreach>
</select>

<!-- SAFE: Dynamic columns with whitelist -->
<select id="findWithSort" resultType="User">
    SELECT * FROM users
    ORDER BY
    <choose>
        <when test="sortColumn == 'name'">name</when>
        <when test="sortColumn == 'email'">email</when>
        <when test="sortColumn == 'created_at'">created_at</when>
        <otherwise>id</otherwise>
    </choose>
    <if test="sortDirection == 'DESC'">DESC</if>
</select>

<!-- UNSAFE: NEVER use ${} for user input -->
<!-- VULNERABLE - DO NOT USE -->
<select id="findByName" resultType="User">
    SELECT * FROM users WHERE name = '${name}'  <!-- SQL INJECTION! -->
</select>
```

---

## Dependency Security

### OWASP Dependency Check

```xml
<!-- pom.xml -->
<plugin>
    <groupId>org.owasp</groupId>
    <artifactId>dependency-check-maven</artifactId>
    <version>9.0.9</version>
    <configuration>
        <failBuildOnCVSS>7</failBuildOnCVSS>
        <suppressionFile>dependency-check-suppressions.xml</suppressionFile>
        <formats>
            <format>HTML</format>
            <format>JSON</format>
        </formats>
    </configuration>
    <executions>
        <execution>
            <goals>
                <goal>check</goal>
            </goals>
        </execution>
    </executions>
</plugin>
```

```xml
<!-- dependency-check-suppressions.xml -->
<?xml version="1.0" encoding="UTF-8"?>
<suppressions xmlns="https://jeremylong.github.io/DependencyCheck/dependency-suppression.1.3.xsd">
    <!-- False positive: not affected by CVE due to configuration -->
    <suppress>
        <notes>Not using affected feature</notes>
        <cve>CVE-2023-XXXXX</cve>
    </suppress>
</suppressions>
```

### Snyk Integration

```yaml
# .github/workflows/security-scan.yml
name: Security Scan

on:
  push:
    branches: [main, develop]
  pull_request:
    branches: [main]
  schedule:
    - cron: '0 0 * * *'  # Daily

jobs:
  snyk:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - name: Set up JDK 21
        uses: actions/setup-java@v4
        with:
          java-version: '21'
          distribution: 'temurin'

      - name: Run Snyk to check for vulnerabilities
        uses: snyk/actions/maven@master
        env:
          SNYK_TOKEN: ${{ secrets.SNYK_TOKEN }}
        with:
          args: --severity-threshold=high

      - name: Upload Snyk report
        uses: github/codeql-action/upload-sarif@v3
        with:
          sarif_file: snyk.sarif
```

### Dependabot Configuration

```yaml
# .github/dependabot.yml
version: 2
updates:
  - package-ecosystem: "maven"
    directory: "/"
    schedule:
      interval: "weekly"
    open-pull-requests-limit: 10
    groups:
      spring:
        patterns:
          - "org.springframework*"
      security:
        patterns:
          - "*security*"
          - "*oauth*"
          - "*jwt*"
    ignore:
      - dependency-name: "*"
        update-types: ["version-update:semver-major"]
```

---

## API Security Checklist

### Authentication

- [ ] Use OAuth 2.0 / OpenID Connect for user authentication
- [ ] Implement proper token validation (signature, expiry, issuer, audience)
- [ ] Use short-lived access tokens (5-15 minutes)
- [ ] Implement refresh token rotation
- [ ] Store tokens securely (HttpOnly cookies or secure storage)
- [ ] Implement account lockout after failed attempts
- [ ] Use strong password hashing (BCrypt with strength 12+)
- [ ] Implement multi-factor authentication for sensitive operations

### Authorization

- [ ] Implement object-level authorization checks
- [ ] Use role-based or attribute-based access control
- [ ] Apply principle of least privilege
- [ ] Validate user permissions on every request
- [ ] Implement rate limiting per user/API key
- [ ] Log authorization failures

### Input Validation

- [ ] Validate all input on server-side
- [ ] Use whitelisting over blacklisting
- [ ] Validate content-type headers
- [ ] Limit request body size
- [ ] Sanitize file uploads
- [ ] Validate URL parameters and query strings

### Data Protection

- [ ] Use TLS 1.2+ for all communications
- [ ] Encrypt sensitive data at rest
- [ ] Never log sensitive data (passwords, tokens, PII)
- [ ] Implement proper error handling (no stack traces)
- [ ] Use parameterized queries for database access
- [ ] Sanitize output to prevent XSS

### Security Headers

- [ ] Content-Security-Policy
- [ ] X-Content-Type-Options: nosniff
- [ ] X-Frame-Options: DENY
- [ ] Strict-Transport-Security
- [ ] Referrer-Policy: strict-origin-when-cross-origin
- [ ] Permissions-Policy

### API Design

- [ ] Use HTTPS only (redirect HTTP)
- [ ] Version your APIs
- [ ] Use proper HTTP methods
- [ ] Return appropriate status codes
- [ ] Implement pagination for list endpoints
- [ ] Document security requirements in OpenAPI spec

### Monitoring & Logging

- [ ] Log all authentication events
- [ ] Log authorization failures
- [ ] Log sensitive operations (admin actions, data export)
- [ ] Implement anomaly detection
- [ ] Set up alerts for security events
- [ ] Retain logs for compliance period

### Dependency Management

- [ ] Keep dependencies up to date
- [ ] Run dependency vulnerability scans
- [ ] Review and minimize dependencies
- [ ] Pin dependency versions
- [ ] Verify dependency signatures

### Infrastructure

- [ ] Use Web Application Firewall (WAF)
- [ ] Implement DDoS protection
- [ ] Separate environments (dev, staging, prod)
- [ ] Secure secrets management (Vault, AWS Secrets Manager)
- [ ] Regular security audits and penetration testing
