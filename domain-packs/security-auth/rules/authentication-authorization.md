# Authentication & Authorization Patterns

Comprehensive guide to implementing authentication and authorization in Spring Boot applications with production-ready code examples.

---

## Table of Contents

1. [OAuth 2.0 Flows](#oauth-20-flows)
2. [JWT Implementation](#jwt-implementation)
3. [Spring Security Configuration](#spring-security-configuration)
4. [API Key Authentication](#api-key-authentication)
5. [Mutual TLS (mTLS)](#mutual-tls-mtls)
6. [Session Management](#session-management)
7. [Access Control Models](#access-control-models)
8. [Multi-Tenancy Authentication](#multi-tenancy-authentication)

---

## OAuth 2.0 Flows

### Flow Selection Decision Tree

```
                    Is it a user-facing application?
                           /              \
                         YES               NO
                          |                 |
                   Has secure backend?   Service-to-Service?
                    /           \              |
                  YES           NO            YES
                   |             |             |
         Authorization Code   PKCE Flow   Client Credentials
                   |             |
            Web App with     SPA / Mobile /
            Server Backend   Native Apps

                   Special Cases:
                   - No keyboard (TV/IoT) → Device Code Flow
                   - Legacy migration → Resource Owner Password (deprecated)
```

### 1. Authorization Code Flow (Web Applications)

**When to Use:**
- Traditional web applications with a secure backend
- Server can safely store client secrets
- User authentication required

**Flow Diagram:**
```
┌──────────┐                              ┌──────────────┐
│   User   │                              │ Auth Server  │
└────┬─────┘                              └──────┬───────┘
     │                                           │
     │  1. Click "Login"                         │
     ├──────────────────────────────────────────►│
     │                                           │
     │  2. Redirect to Auth Server               │
     │◄──────────────────────────────────────────┤
     │                                           │
     │  3. User authenticates                    │
     ├──────────────────────────────────────────►│
     │                                           │
     │  4. Redirect with Authorization Code      │
     │◄──────────────────────────────────────────┤
     │                                           │
┌────┴─────┐                                     │
│  Client  │  5. Exchange code + client_secret   │
│  Server  ├────────────────────────────────────►│
│          │                                     │
│          │  6. Access Token + Refresh Token    │
│          │◄────────────────────────────────────┤
└──────────┘                                     │
```

**Spring Security OAuth2 Client Configuration:**

```java
// application.yml
spring:
  security:
    oauth2:
      client:
        registration:
          okta:
            client-id: ${OAUTH_CLIENT_ID}
            client-secret: ${OAUTH_CLIENT_SECRET}
            scope: openid, profile, email
            authorization-grant-type: authorization_code
            redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
        provider:
          okta:
            issuer-uri: https://your-domain.okta.com/oauth2/default
```

```java
@Configuration
@EnableWebSecurity
public class OAuth2LoginSecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/public/**").permitAll()
                .anyRequest().authenticated()
            )
            .oauth2Login(oauth2 -> oauth2
                .loginPage("/login")
                .defaultSuccessUrl("/dashboard", true)
                .failureUrl("/login?error=true")
                .userInfoEndpoint(userInfo -> userInfo
                    .userService(customOAuth2UserService())
                )
            )
            .build();
    }

    @Bean
    public OAuth2UserService<OAuth2UserRequest, OAuth2User> customOAuth2UserService() {
        return new CustomOAuth2UserService();
    }
}
```

```java
@Service
@RequiredArgsConstructor
public class CustomOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private final UserRepository userRepository;
    private final DefaultOAuth2UserService delegate = new DefaultOAuth2UserService();

    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
        OAuth2User oAuth2User = delegate.loadUser(userRequest);

        String email = oAuth2User.getAttribute("email");
        String provider = userRequest.getClientRegistration().getRegistrationId();

        // Provision or update local user
        User user = userRepository.findByEmail(email)
            .orElseGet(() -> createUser(oAuth2User, provider));

        return new CustomOAuth2User(oAuth2User, user);
    }

    private User createUser(OAuth2User oAuth2User, String provider) {
        User user = User.builder()
            .email(oAuth2User.getAttribute("email"))
            .name(oAuth2User.getAttribute("name"))
            .provider(provider)
            .providerId(oAuth2User.getAttribute("sub"))
            .build();
        return userRepository.save(user);
    }
}
```

---

### 2. Authorization Code + PKCE (SPA/Mobile Apps)

**When to Use:**
- Single Page Applications (React, Angular, Vue)
- Mobile applications (iOS, Android)
- Desktop applications
- Any client that cannot securely store secrets

**Why PKCE (Proof Key for Code Exchange):**
- Prevents authorization code interception attacks
- No client secret required
- Code verifier/challenge mechanism ensures only the original requester can exchange the code

**Flow Diagram:**
```
┌──────────────┐                           ┌──────────────┐
│  SPA/Mobile  │                           │ Auth Server  │
└──────┬───────┘                           └──────┬───────┘
       │                                          │
       │  1. Generate code_verifier (random)      │
       │     Generate code_challenge =            │
       │        BASE64URL(SHA256(code_verifier))  │
       │                                          │
       │  2. Authorization Request +              │
       │     code_challenge + code_challenge_method=S256
       ├─────────────────────────────────────────►│
       │                                          │
       │  3. User authenticates                   │
       │                                          │
       │  4. Authorization Code                   │
       │◄─────────────────────────────────────────┤
       │                                          │
       │  5. Token Request + code + code_verifier │
       ├─────────────────────────────────────────►│
       │                                          │
       │  6. Verify: SHA256(code_verifier) ==     │
       │            code_challenge                │
       │                                          │
       │  7. Access Token (+ Refresh Token)       │
       │◄─────────────────────────────────────────┤
       │                                          │
```

**Spring Authorization Server - PKCE Support:**

```java
@Configuration
public class AuthorizationServerConfig {

    @Bean
    public RegisteredClientRepository registeredClientRepository() {
        RegisteredClient publicClient = RegisteredClient.withId(UUID.randomUUID().toString())
            .clientId("spa-client")
            // No client secret for public clients
            .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
            .redirectUri("http://localhost:3000/callback")
            .scope(OidcScopes.OPENID)
            .scope(OidcScopes.PROFILE)
            .clientSettings(ClientSettings.builder()
                // Require PKCE for public clients
                .requireProofKey(true)
                .requireAuthorizationConsent(true)
                .build())
            .tokenSettings(TokenSettings.builder()
                .accessTokenTimeToLive(Duration.ofMinutes(15))
                .refreshTokenTimeToLive(Duration.ofDays(7))
                .reuseRefreshTokens(false)
                .build())
            .build();

        return new InMemoryRegisteredClientRepository(publicClient);
    }
}
```

**React SPA Integration (using oidc-client-ts):**

```typescript
// authConfig.ts
import { UserManager, WebStorageStateStore } from 'oidc-client-ts';

const config = {
  authority: 'https://auth.example.com',
  client_id: 'spa-client',
  redirect_uri: 'http://localhost:3000/callback',
  response_type: 'code',
  scope: 'openid profile email',
  // PKCE is enabled by default in oidc-client-ts
  automaticSilentRenew: true,
  userStore: new WebStorageStateStore({ store: window.sessionStorage })
};

export const userManager = new UserManager(config);
```

---

### 3. Client Credentials Flow (Service-to-Service)

**When to Use:**
- Microservice-to-microservice communication
- Backend services accessing APIs
- Scheduled jobs/batch processing
- No user context required

**Flow Diagram:**
```
┌──────────────┐                           ┌──────────────┐
│   Service A  │                           │ Auth Server  │
└──────┬───────┘                           └──────┬───────┘
       │                                          │
       │  1. POST /oauth/token                    │
       │     grant_type=client_credentials        │
       │     client_id=service-a                  │
       │     client_secret=****                   │
       │     scope=api.read api.write             │
       ├─────────────────────────────────────────►│
       │                                          │
       │  2. Access Token (no refresh token)      │
       │◄─────────────────────────────────────────┤
       │                                          │
┌──────┴───────┐                                  │
│   Service B  │                                  │
└──────┬───────┘                                  │
       │  3. API Call with Bearer token           │
       ├─────────────────────────────────────────►│
       │                                          │
```

**Spring Boot Client Implementation:**

```java
// application.yml
spring:
  security:
    oauth2:
      client:
        registration:
          payment-service:
            client-id: ${PAYMENT_SERVICE_CLIENT_ID}
            client-secret: ${PAYMENT_SERVICE_CLIENT_SECRET}
            authorization-grant-type: client_credentials
            scope: payment.read, payment.write
        provider:
          payment-service:
            token-uri: https://auth.example.com/oauth2/token
```

```java
@Configuration
public class OAuth2ClientConfig {

    @Bean
    public OAuth2AuthorizedClientManager authorizedClientManager(
            ClientRegistrationRepository clientRegistrationRepository,
            OAuth2AuthorizedClientRepository authorizedClientRepository) {

        OAuth2AuthorizedClientProvider authorizedClientProvider =
            OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials()
                .refreshToken()
                .build();

        DefaultOAuth2AuthorizedClientManager authorizedClientManager =
            new DefaultOAuth2AuthorizedClientManager(
                clientRegistrationRepository, authorizedClientRepository);
        authorizedClientManager.setAuthorizedClientProvider(authorizedClientProvider);

        return authorizedClientManager;
    }

    @Bean
    public WebClient webClient(OAuth2AuthorizedClientManager authorizedClientManager) {
        ServletOAuth2AuthorizedClientExchangeFilterFunction oauth2Client =
            new ServletOAuth2AuthorizedClientExchangeFilterFunction(authorizedClientManager);

        oauth2Client.setDefaultClientRegistrationId("payment-service");

        return WebClient.builder()
            .apply(oauth2Client.oauth2Configuration())
            .build();
    }
}
```

```java
@Service
@RequiredArgsConstructor
public class PaymentServiceClient {

    private final WebClient webClient;

    public Mono<PaymentResponse> processPayment(PaymentRequest request) {
        return webClient.post()
            .uri("https://api.payment-service.com/payments")
            .bodyValue(request)
            .retrieve()
            .bodyToMono(PaymentResponse.class);
    }
}
```

---

### 4. Device Code Flow (IoT/TV/CLI)

**When to Use:**
- Smart TVs, gaming consoles
- IoT devices without keyboards
- CLI applications
- Devices with limited input capabilities

**Flow Diagram:**
```
┌──────────────┐                           ┌──────────────┐
│  TV/Device   │                           │ Auth Server  │
└──────┬───────┘                           └──────┬───────┘
       │                                          │
       │  1. POST /device/code                    │
       │     client_id=tv-app                     │
       ├─────────────────────────────────────────►│
       │                                          │
       │  2. device_code, user_code,              │
       │     verification_uri, interval           │
       │◄─────────────────────────────────────────┤
       │                                          │
       │  Display: "Go to https://auth.example.com/device
       │            Enter code: ABCD-1234"        │
       │                                          │
┌──────┴───────┐                                  │
│ User's Phone │  3. User visits URL, enters code │
└──────┬───────┘     and authenticates            │
       ├─────────────────────────────────────────►│
       │                                          │
┌──────┴───────┐                                  │
│  TV/Device   │  4. Poll: POST /oauth/token      │
│              │     grant_type=device_code       │
│              │     device_code=****             │
│              ├─────────────────────────────────►│
│              │                                  │
│              │  5. (pending) → retry after interval
│              │  5. (success) → Access Token     │
│              │◄─────────────────────────────────┤
└──────────────┘                                  │
```

**Device Flow Polling Implementation:**

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class DeviceCodeAuthService {

    private final RestTemplate restTemplate;
    private final String tokenEndpoint = "https://auth.example.com/oauth2/token";
    private final String deviceEndpoint = "https://auth.example.com/oauth2/device_authorization";

    public DeviceAuthorizationResponse initiateDeviceAuth(String clientId, String scope) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("client_id", clientId);
        params.add("scope", scope);

        return restTemplate.postForObject(
            deviceEndpoint,
            new HttpEntity<>(params, createFormHeaders()),
            DeviceAuthorizationResponse.class
        );
    }

    public CompletableFuture<TokenResponse> pollForToken(
            String clientId,
            String deviceCode,
            int intervalSeconds) {

        return CompletableFuture.supplyAsync(() -> {
            while (true) {
                try {
                    Thread.sleep(intervalSeconds * 1000L);

                    MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
                    params.add("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
                    params.add("client_id", clientId);
                    params.add("device_code", deviceCode);

                    ResponseEntity<TokenResponse> response = restTemplate.exchange(
                        tokenEndpoint,
                        HttpMethod.POST,
                        new HttpEntity<>(params, createFormHeaders()),
                        TokenResponse.class
                    );

                    return response.getBody();

                } catch (HttpClientErrorException e) {
                    String error = extractError(e.getResponseBodyAsString());

                    switch (error) {
                        case "authorization_pending":
                            log.debug("Authorization pending, continuing to poll...");
                            continue;
                        case "slow_down":
                            log.debug("Slowing down polling...");
                            intervalSeconds += 5;
                            continue;
                        case "expired_token":
                            throw new DeviceCodeExpiredException("Device code expired");
                        case "access_denied":
                            throw new AccessDeniedException("User denied access");
                        default:
                            throw new OAuth2AuthenticationException(error);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Polling interrupted", e);
                }
            }
        });
    }

    private HttpHeaders createFormHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        return headers;
    }
}
```

---

## JWT Implementation

### JWT Structure

```
┌─────────────────────────────────────────────────────────────────────┐
│                              JWT Token                               │
├─────────────────┬─────────────────────────┬─────────────────────────┤
│     Header      │        Payload          │       Signature         │
│   (Base64URL)   │      (Base64URL)        │      (Base64URL)        │
├─────────────────┼─────────────────────────┼─────────────────────────┤
│ {               │ {                       │ HMACSHA256(             │
│   "alg":"RS256",│   "sub":"user123",      │   base64UrlEncode(header)│
│   "typ":"JWT",  │   "iss":"auth.example", │   + "." +               │
│   "kid":"key-1" │   "aud":"api.example",  │   base64UrlEncode(payload),│
│ }               │   "exp":1735689600,     │   secret                │
│                 │   "iat":1735686000,     │ )                       │
│                 │   "roles":["USER"],     │                         │
│                 │   "tenant_id":"t-123"   │                         │
│                 │ }                       │                         │
└─────────────────┴─────────────────────────┴─────────────────────────┘
         │                    │                        │
         └────────────────────┼────────────────────────┘
                              │
                    xxxxx.yyyyy.zzzzz
```

### Access Token vs Refresh Token

| Aspect | Access Token | Refresh Token |
|--------|--------------|---------------|
| **Purpose** | Authorize API requests | Obtain new access tokens |
| **Lifetime** | Short (5-15 minutes) | Long (days to weeks) |
| **Storage** | Memory (SPA) or HttpOnly cookie | Secure storage, HttpOnly cookie |
| **Contains** | User claims, permissions | Minimal claims (user ID) |
| **Transmission** | Every API request | Only to token endpoint |
| **Revocation** | Difficult (stateless) | Server-side revocation list |

### JWT Service Implementation

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class JwtService {

    private final JwtProperties jwtProperties;
    private final RefreshTokenRepository refreshTokenRepository;

    private SecretKey accessTokenKey;
    private SecretKey refreshTokenKey;

    @PostConstruct
    public void init() {
        this.accessTokenKey = Keys.hmacShaKeyFor(
            Decoders.BASE64.decode(jwtProperties.getAccessTokenSecret())
        );
        this.refreshTokenKey = Keys.hmacShaKeyFor(
            Decoders.BASE64.decode(jwtProperties.getRefreshTokenSecret())
        );
    }

    /**
     * Generate access token with user claims.
     */
    public String generateAccessToken(UserDetails userDetails, Map<String, Object> extraClaims) {
        return Jwts.builder()
            .header()
                .type("JWT")
                .and()
            .subject(userDetails.getUsername())
            .issuer(jwtProperties.getIssuer())
            .audience().add(jwtProperties.getAudience()).and()
            .issuedAt(new Date())
            .expiration(new Date(System.currentTimeMillis() +
                jwtProperties.getAccessTokenExpiration().toMillis()))
            .claims(extraClaims)
            .claim("roles", userDetails.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toList()))
            .signWith(accessTokenKey, Jwts.SIG.HS256)
            .compact();
    }

    /**
     * Generate refresh token and persist for rotation.
     */
    public String generateRefreshToken(String userId) {
        String tokenId = UUID.randomUUID().toString();
        Date expiration = new Date(System.currentTimeMillis() +
            jwtProperties.getRefreshTokenExpiration().toMillis());

        String token = Jwts.builder()
            .id(tokenId)
            .subject(userId)
            .issuer(jwtProperties.getIssuer())
            .issuedAt(new Date())
            .expiration(expiration)
            .signWith(refreshTokenKey, Jwts.SIG.HS256)
            .compact();

        // Persist for rotation and revocation
        RefreshToken refreshToken = RefreshToken.builder()
            .id(tokenId)
            .userId(userId)
            .token(token)
            .expiresAt(expiration.toInstant())
            .build();
        refreshTokenRepository.save(refreshToken);

        return token;
    }

    /**
     * Validate and parse access token.
     */
    public Claims validateAccessToken(String token) {
        try {
            return Jwts.parser()
                .verifyWith(accessTokenKey)
                .requireIssuer(jwtProperties.getIssuer())
                .requireAudience(jwtProperties.getAudience())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        } catch (ExpiredJwtException e) {
            throw new TokenExpiredException("Access token expired", e);
        } catch (JwtException e) {
            throw new InvalidTokenException("Invalid access token", e);
        }
    }

    /**
     * Rotate refresh token - invalidate old, issue new.
     */
    @Transactional
    public TokenPair rotateRefreshToken(String oldRefreshToken) {
        Claims claims;
        try {
            claims = Jwts.parser()
                .verifyWith(refreshTokenKey)
                .build()
                .parseSignedClaims(oldRefreshToken)
                .getPayload();
        } catch (JwtException e) {
            throw new InvalidTokenException("Invalid refresh token", e);
        }

        String tokenId = claims.getId();
        String userId = claims.getSubject();

        // Check if token exists and not revoked
        RefreshToken storedToken = refreshTokenRepository.findById(tokenId)
            .orElseThrow(() -> new InvalidTokenException("Refresh token not found or revoked"));

        if (storedToken.isRevoked()) {
            // Potential token theft - revoke all user tokens
            log.warn("Attempted use of revoked refresh token for user: {}", userId);
            refreshTokenRepository.revokeAllByUserId(userId);
            throw new SecurityException("Token reuse detected - all sessions revoked");
        }

        // Revoke old token
        storedToken.setRevoked(true);
        storedToken.setRevokedAt(Instant.now());
        refreshTokenRepository.save(storedToken);

        // Issue new tokens
        UserDetails userDetails = loadUserDetails(userId);
        String newAccessToken = generateAccessToken(userDetails, Map.of());
        String newRefreshToken = generateRefreshToken(userId);

        return new TokenPair(newAccessToken, newRefreshToken);
    }

    public void revokeRefreshToken(String tokenId) {
        refreshTokenRepository.findById(tokenId)
            .ifPresent(token -> {
                token.setRevoked(true);
                token.setRevokedAt(Instant.now());
                refreshTokenRepository.save(token);
            });
    }

    public void revokeAllUserTokens(String userId) {
        refreshTokenRepository.revokeAllByUserId(userId);
    }
}
```

### JWT Authentication Filter

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7);

        try {
            Claims claims = jwtService.validateAccessToken(token);
            String username = claims.getSubject();

            if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                UserDetails userDetails = userDetailsService.loadUserByUsername(username);

                // Additional validation
                if (isTokenValid(claims, userDetails)) {
                    UsernamePasswordAuthenticationToken authToken =
                        new UsernamePasswordAuthenticationToken(
                            userDetails,
                            null,
                            userDetails.getAuthorities()
                        );
                    authToken.setDetails(new WebAuthenticationDetailsSource()
                        .buildDetails(request));

                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            }
        } catch (TokenExpiredException e) {
            log.debug("Access token expired: {}", e.getMessage());
            response.setHeader("X-Token-Expired", "true");
        } catch (InvalidTokenException e) {
            log.warn("Invalid token: {}", e.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private boolean isTokenValid(Claims claims, UserDetails userDetails) {
        // Verify user is still active
        if (!userDetails.isEnabled()) {
            return false;
        }

        // Check token issued after password change
        if (userDetails instanceof CustomUserDetails customUser) {
            Date tokenIssuedAt = claims.getIssuedAt();
            Instant passwordChangedAt = customUser.getPasswordChangedAt();

            if (passwordChangedAt != null &&
                tokenIssuedAt.toInstant().isBefore(passwordChangedAt)) {
                return false;
            }
        }

        return true;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/api/v1/auth/") ||
               path.startsWith("/actuator/") ||
               path.equals("/api/v1/health");
    }
}
```

---

## Spring Security Configuration

### SecurityFilterChain (Spring Boot 3.x)

```java
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final CustomUserDetailsService userDetailsService;
    private final CustomAuthenticationEntryPoint authEntryPoint;
    private final CustomAccessDeniedHandler accessDeniedHandler;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            // Disable CSRF for stateless API
            .csrf(csrf -> csrf.disable())

            // Enable CORS
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))

            // Stateless session
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))

            // Exception handling
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(authEntryPoint)
                .accessDeniedHandler(accessDeniedHandler))

            // Authorization rules
            .authorizeHttpRequests(auth -> auth
                // Public endpoints
                .requestMatchers("/api/v1/auth/**").permitAll()
                .requestMatchers("/api/v1/public/**").permitAll()
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .requestMatchers("/swagger-ui/**", "/v3/api-docs/**").permitAll()

                // Role-based access
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/v1/users/**").hasAnyRole("USER", "ADMIN")

                // Method-specific rules
                .requestMatchers(HttpMethod.DELETE, "/api/v1/**").hasRole("ADMIN")

                // All other requests require authentication
                .anyRequest().authenticated()
            )

            // Add JWT filter
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)

            // Authentication provider
            .authenticationProvider(authenticationProvider())

            .build();
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config)
            throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(
            "https://app.example.com",
            "https://admin.example.com"
        ));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("X-Token-Expired"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
```

### Method-Level Security

```java
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    /**
     * Any authenticated user can view their own orders.
     */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Page<OrderResponse>> getMyOrders(
            @AuthenticationPrincipal CustomUserDetails user,
            Pageable pageable) {
        return ResponseEntity.ok(orderService.findByUserId(user.getId(), pageable));
    }

    /**
     * Users can only view their own orders, admins can view any.
     */
    @GetMapping("/{orderId}")
    @PreAuthorize("hasRole('ADMIN') or @orderSecurityService.isOwner(#orderId, authentication)")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable Long orderId) {
        return ResponseEntity.ok(orderService.findById(orderId));
    }

    /**
     * Custom SpEL expression for complex authorization.
     */
    @PostMapping("/{orderId}/cancel")
    @PreAuthorize("@orderSecurityService.canCancel(#orderId, authentication)")
    public ResponseEntity<OrderResponse> cancelOrder(@PathVariable Long orderId) {
        return ResponseEntity.ok(orderService.cancel(orderId));
    }

    /**
     * Role hierarchy: ADMIN can do everything USER can.
     */
    @DeleteMapping("/{orderId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteOrder(@PathVariable Long orderId) {
        orderService.delete(orderId);
        return ResponseEntity.noContent().build();
    }
}
```

```java
@Service("orderSecurityService")
@RequiredArgsConstructor
public class OrderSecurityService {

    private final OrderRepository orderRepository;

    public boolean isOwner(Long orderId, Authentication authentication) {
        if (authentication == null) return false;

        CustomUserDetails user = (CustomUserDetails) authentication.getPrincipal();
        return orderRepository.findById(orderId)
            .map(order -> order.getUserId().equals(user.getId()))
            .orElse(false);
    }

    public boolean canCancel(Long orderId, Authentication authentication) {
        if (hasRole(authentication, "ADMIN")) {
            return true;
        }

        if (!isOwner(orderId, authentication)) {
            return false;
        }

        // Business rule: can only cancel within 24 hours
        return orderRepository.findById(orderId)
            .map(order -> order.getCreatedAt()
                .isAfter(LocalDateTime.now().minusHours(24)))
            .orElse(false);
    }

    private boolean hasRole(Authentication auth, String role) {
        return auth.getAuthorities().stream()
            .anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }
}
```

### Custom UserDetailsService

```java
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByEmailWithRoles(username)
            .orElseThrow(() -> new UsernameNotFoundException(
                "User not found: " + username));

        return CustomUserDetails.builder()
            .id(user.getId())
            .email(user.getEmail())
            .password(user.getPassword())
            .enabled(user.isEnabled())
            .accountNonLocked(!user.isLocked())
            .passwordChangedAt(user.getPasswordChangedAt())
            .tenantId(user.getTenantId())
            .authorities(buildAuthorities(user))
            .build();
    }

    private Collection<? extends GrantedAuthority> buildAuthorities(User user) {
        Set<GrantedAuthority> authorities = new HashSet<>();

        // Add roles
        user.getRoles().forEach(role -> {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role.getName()));

            // Add permissions from roles
            role.getPermissions().forEach(permission ->
                authorities.add(new SimpleGrantedAuthority(permission.getName()))
            );
        });

        return authorities;
    }
}
```

### Password Encoding

```java
@Configuration
public class PasswordConfig {

    /**
     * BCrypt with strength 12 (2^12 iterations).
     * Recommended: 10-12 for web apps, 14+ for highly sensitive.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Alternative: Argon2 (memory-hard, resistant to GPU attacks).
     */
    @Bean
    @Profile("high-security")
    public PasswordEncoder argon2PasswordEncoder() {
        return new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
    }

    /**
     * Delegating encoder for migration scenarios.
     */
    @Bean
    @Profile("migration")
    public PasswordEncoder delegatingPasswordEncoder() {
        Map<String, PasswordEncoder> encoders = new HashMap<>();
        encoders.put("bcrypt", new BCryptPasswordEncoder(12));
        encoders.put("argon2", new Argon2PasswordEncoder(16, 32, 1, 65536, 3));
        encoders.put("sha256", new StandardPasswordEncoder()); // Legacy

        DelegatingPasswordEncoder delegating =
            new DelegatingPasswordEncoder("bcrypt", encoders);
        delegating.setDefaultPasswordEncoderForMatches(new BCryptPasswordEncoder(12));

        return delegating;
    }
}
```

---

## API Key Authentication

```java
@Component
@RequiredArgsConstructor
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final String API_KEY_HEADER = "X-API-Key";
    private final ApiKeyService apiKeyService;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String apiKey = request.getHeader(API_KEY_HEADER);

        if (apiKey != null) {
            ApiKeyDetails keyDetails = apiKeyService.validateKey(apiKey);

            if (keyDetails != null) {
                ApiKeyAuthenticationToken authentication = new ApiKeyAuthenticationToken(
                    keyDetails,
                    keyDetails.getAuthorities()
                );
                authentication.setDetails(new WebAuthenticationDetailsSource()
                    .buildDetails(request));

                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        filterChain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Only apply to /api/v1/external/** endpoints
        return !request.getRequestURI().startsWith("/api/v1/external/");
    }
}
```

```java
@Service
@RequiredArgsConstructor
public class ApiKeyService {

    private final ApiKeyRepository apiKeyRepository;
    private final PasswordEncoder passwordEncoder;

    public String generateApiKey(String name, String clientId, Set<String> scopes) {
        // Generate random key
        String rawKey = "sk_" + generateSecureRandom(32);

        // Store hashed version
        ApiKey apiKey = ApiKey.builder()
            .id(UUID.randomUUID().toString())
            .name(name)
            .clientId(clientId)
            .keyHash(passwordEncoder.encode(rawKey))
            .keyPrefix(rawKey.substring(0, 10)) // For identification
            .scopes(scopes)
            .createdAt(Instant.now())
            .build();

        apiKeyRepository.save(apiKey);

        // Return raw key only once
        return rawKey;
    }

    @Cacheable(value = "apiKeys", key = "#apiKey.substring(0, 10)")
    public ApiKeyDetails validateKey(String apiKey) {
        String prefix = apiKey.substring(0, Math.min(10, apiKey.length()));

        return apiKeyRepository.findByKeyPrefix(prefix)
            .filter(key -> passwordEncoder.matches(apiKey, key.getKeyHash()))
            .filter(key -> !key.isRevoked())
            .filter(key -> key.getExpiresAt() == null ||
                          key.getExpiresAt().isAfter(Instant.now()))
            .map(this::toApiKeyDetails)
            .orElse(null);
    }

    private String generateSecureRandom(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
```

---

## Mutual TLS (mTLS)

### Server Configuration

```yaml
# application.yml
server:
  port: 8443
  ssl:
    enabled: true
    key-store: classpath:keystore/server.p12
    key-store-password: ${SSL_KEYSTORE_PASSWORD}
    key-store-type: PKCS12
    key-alias: server

    # Client certificate authentication
    client-auth: need  # 'need' = required, 'want' = optional
    trust-store: classpath:keystore/truststore.p12
    trust-store-password: ${SSL_TRUSTSTORE_PASSWORD}
    trust-store-type: PKCS12
```

### mTLS Security Configuration

```java
@Configuration
@EnableWebSecurity
public class MtlsSecurityConfig {

    @Bean
    public SecurityFilterChain mtlsSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
            .x509(x509 -> x509
                .subjectPrincipalRegex("CN=(.*?)(?:,|$)")
                .userDetailsService(mtlsUserDetailsService())
            )
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/internal/**").authenticated()
                .anyRequest().denyAll()
            )
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .build();
    }

    @Bean
    public UserDetailsService mtlsUserDetailsService() {
        return username -> {
            // Username is extracted from certificate CN
            // Validate against allowed service list
            if (isAllowedService(username)) {
                return User.builder()
                    .username(username)
                    .password("") // No password for cert auth
                    .authorities("ROLE_SERVICE")
                    .build();
            }
            throw new UsernameNotFoundException("Unknown service: " + username);
        };
    }

    private boolean isAllowedService(String serviceName) {
        return Set.of("payment-service", "order-service", "inventory-service")
            .contains(serviceName);
    }
}
```

### mTLS Client (WebClient)

```java
@Configuration
public class MtlsWebClientConfig {

    @Value("${client.ssl.key-store}")
    private Resource keyStore;

    @Value("${client.ssl.key-store-password}")
    private String keyStorePassword;

    @Value("${client.ssl.trust-store}")
    private Resource trustStore;

    @Value("${client.ssl.trust-store-password}")
    private String trustStorePassword;

    @Bean
    public WebClient mtlsWebClient() throws Exception {
        SslContext sslContext = SslContextBuilder.forClient()
            .keyManager(loadKeyManagerFactory())
            .trustManager(loadTrustManagerFactory())
            .build();

        HttpClient httpClient = HttpClient.create()
            .secure(spec -> spec.sslContext(sslContext));

        return WebClient.builder()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .build();
    }

    private KeyManagerFactory loadKeyManagerFactory() throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(keyStore.getInputStream(), keyStorePassword.toCharArray());

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, keyStorePassword.toCharArray());

        return kmf;
    }

    private TrustManagerFactory loadTrustManagerFactory() throws Exception {
        KeyStore ts = KeyStore.getInstance("PKCS12");
        ts.load(trustStore.getInputStream(), trustStorePassword.toCharArray());

        TrustManagerFactory tmf = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ts);

        return tmf;
    }
}
```

---

## Session Management

### Stateless (JWT) vs Stateful (Session)

| Aspect | Stateless (JWT) | Stateful (Session) |
|--------|-----------------|-------------------|
| **Scalability** | Excellent (no server state) | Requires session replication |
| **Revocation** | Difficult (need blocklist) | Immediate |
| **Performance** | Token validation overhead | Session lookup overhead |
| **Security** | Token theft = full access until expiry | Session theft = revocable |
| **Mobile/API** | Preferred | Less suitable |
| **Traditional Web** | Works | Natural fit |

### Redis Session Store

```java
@Configuration
@EnableRedisHttpSession(maxInactiveIntervalInSeconds = 3600)
public class RedisSessionConfig {

    @Bean
    public RedisConnectionFactory redisConnectionFactory() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration();
        config.setHostName("redis.example.com");
        config.setPort(6379);
        config.setPassword(RedisPassword.of("${REDIS_PASSWORD}"));
        config.setDatabase(1); // Separate DB for sessions

        return new LettuceConnectionFactory(config);
    }

    @Bean
    public RedisSerializer<Object> springSessionDefaultRedisSerializer() {
        return new GenericJackson2JsonRedisSerializer();
    }

    @Bean
    public CookieSerializer cookieSerializer() {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName("SESSIONID");
        serializer.setCookiePath("/");
        serializer.setDomainNamePattern("^.+?\\.(\\w+\\.[a-z]+)$");
        serializer.setSameSite("Strict");
        serializer.setUseSecureCookie(true);
        serializer.setUseHttpOnlyCookie(true);
        return serializer;
    }
}
```

```java
@Configuration
@EnableWebSecurity
public class SessionSecurityConfig {

    @Bean
    public SecurityFilterChain sessionSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                .maximumSessions(2)
                .maxSessionsPreventsLogin(false)
                .expiredUrl("/login?expired")
                .sessionRegistry(sessionRegistry())
            )
            .rememberMe(remember -> remember
                .key("unique-and-secret-key")
                .tokenValiditySeconds(86400 * 14) // 14 days
                .rememberMeParameter("remember-me")
            )
            .build();
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }
}
```

---

## Access Control Models

### RBAC (Role-Based Access Control)

```
┌─────────┐      ┌─────────┐      ┌──────────────┐
│  User   │──────│  Role   │──────│  Permission  │
└─────────┘  n:m └─────────┘  n:m └──────────────┘
     │              │                    │
   Alice         ADMIN              order:read
   Bob           USER               order:write
   Carol         MANAGER            user:manage
```

```java
@Entity
@Table(name = "roles")
public class Role {
    @Id
    private Long id;
    private String name;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "role_permissions",
        joinColumns = @JoinColumn(name = "role_id"),
        inverseJoinColumns = @JoinColumn(name = "permission_id")
    )
    private Set<Permission> permissions;
}

// Authorization check
@PreAuthorize("hasRole('ADMIN') or hasAuthority('order:write')")
public Order updateOrder(Long id, OrderRequest request) { }
```

### ABAC (Attribute-Based Access Control)

```java
@Service
public class AbacAuthorizationService {

    /**
     * ABAC policy evaluation.
     * Considers: subject, resource, action, environment.
     */
    public boolean evaluate(
            Authentication subject,
            Object resource,
            String action,
            Map<String, Object> environment) {

        // Example policy: Users can only edit their own orders during business hours
        if (resource instanceof Order order && "UPDATE".equals(action)) {
            CustomUserDetails user = (CustomUserDetails) subject.getPrincipal();

            // Subject attribute
            boolean isOwner = order.getUserId().equals(user.getId());

            // Environment attribute
            LocalTime now = LocalTime.now();
            boolean isBusinessHours = now.isAfter(LocalTime.of(9, 0)) &&
                                      now.isBefore(LocalTime.of(17, 0));

            // Resource attribute
            boolean isPending = order.getStatus() == OrderStatus.PENDING;

            // Admin bypass
            if (hasRole(subject, "ADMIN")) {
                return true;
            }

            return isOwner && isBusinessHours && isPending;
        }

        return false;
    }
}
```

### ReBAC (Relationship-Based Access Control)

```java
/**
 * ReBAC using a graph-like relationship model.
 * Example: Google Zanzibar-style authorization.
 */
@Service
@RequiredArgsConstructor
public class RebacAuthorizationService {

    private final RelationshipRepository relationshipRepository;

    /**
     * Check: Does user have relation to resource?
     * e.g., user:alice is viewer of document:budget-2024
     */
    public boolean check(String subjectType, String subjectId,
                         String relation,
                         String objectType, String objectId) {

        // Direct relationship check
        if (relationshipRepository.exists(
                subjectType, subjectId, relation, objectType, objectId)) {
            return true;
        }

        // Traverse through groups/parent relationships
        // e.g., user:alice is member of group:finance
        //       group:finance is viewer of document:budget-2024
        Set<String> groups = relationshipRepository.findRelated(
            subjectType, subjectId, "member", "group");

        for (String groupId : groups) {
            if (relationshipRepository.exists(
                    "group", groupId, relation, objectType, objectId)) {
                return true;
            }
        }

        // Inheritance: viewer < editor < owner
        if ("viewer".equals(relation)) {
            return check(subjectType, subjectId, "editor", objectType, objectId);
        }
        if ("editor".equals(relation)) {
            return check(subjectType, subjectId, "owner", objectType, objectId);
        }

        return false;
    }
}
```

---

## Multi-Tenancy Authentication

### Tenant Resolution Strategies

```java
/**
 * Strategy 1: Subdomain-based tenant resolution.
 * e.g., tenant1.app.example.com
 */
@Component
public class SubdomainTenantResolver implements TenantResolver {

    @Override
    public String resolveTenant(HttpServletRequest request) {
        String host = request.getServerName();
        // Extract tenant from subdomain
        String[] parts = host.split("\\.");
        if (parts.length >= 3) {
            return parts[0]; // tenant1
        }
        throw new TenantNotFoundException("Cannot resolve tenant from: " + host);
    }
}

/**
 * Strategy 2: Header-based tenant resolution.
 * e.g., X-Tenant-ID: tenant1
 */
@Component
public class HeaderTenantResolver implements TenantResolver {

    @Override
    public String resolveTenant(HttpServletRequest request) {
        String tenantId = request.getHeader("X-Tenant-ID");
        if (tenantId == null || tenantId.isBlank()) {
            throw new TenantNotFoundException("X-Tenant-ID header required");
        }
        return tenantId;
    }
}

/**
 * Strategy 3: JWT claim-based tenant resolution.
 */
@Component
@RequiredArgsConstructor
public class JwtTenantResolver implements TenantResolver {

    private final JwtService jwtService;

    @Override
    public String resolveTenant(HttpServletRequest request) {
        String token = extractToken(request);
        if (token != null) {
            Claims claims = jwtService.validateAccessToken(token);
            return claims.get("tenant_id", String.class);
        }
        throw new TenantNotFoundException("Cannot resolve tenant from JWT");
    }
}
```

### Multi-Tenant Security Filter

```java
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TenantContextFilter extends OncePerRequestFilter {

    private final TenantResolver tenantResolver;
    private final TenantRepository tenantRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        try {
            String tenantId = tenantResolver.resolveTenant(request);

            // Validate tenant exists and is active
            Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new TenantNotFoundException(tenantId));

            if (!tenant.isActive()) {
                throw new TenantSuspendedException(tenantId);
            }

            // Set tenant context (ThreadLocal)
            TenantContext.setCurrentTenant(tenantId);

            filterChain.doFilter(request, response);

        } finally {
            TenantContext.clear();
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator/") ||
               path.startsWith("/api/v1/public/");
    }
}
```

### Tenant-Aware Data Access

```java
/**
 * Hibernate filter for automatic tenant filtering.
 */
@FilterDef(
    name = "tenantFilter",
    parameters = @ParamDef(name = "tenantId", type = String.class)
)
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
@Entity
@Table(name = "orders")
public class Order {
    @Id
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    // ... other fields
}

/**
 * Enable tenant filter in repository layer.
 */
@Aspect
@Component
@RequiredArgsConstructor
public class TenantFilterAspect {

    private final EntityManager entityManager;

    @Before("execution(* com.example..repository.*Repository.*(..))")
    public void enableTenantFilter() {
        String tenantId = TenantContext.getCurrentTenant();
        if (tenantId != null) {
            Session session = entityManager.unwrap(Session.class);
            session.enableFilter("tenantFilter")
                   .setParameter("tenantId", tenantId);
        }
    }
}
```

---

## Checklist

### Authentication Implementation

- [ ] OAuth 2.0 flow selected based on client type
- [ ] PKCE enabled for public clients
- [ ] JWT tokens use appropriate expiration times
- [ ] Refresh token rotation implemented
- [ ] Token revocation mechanism in place
- [ ] Password hashing uses BCrypt (strength 12+) or Argon2
- [ ] Brute force protection (rate limiting, account lockout)

### Authorization Implementation

- [ ] Method-level security with @PreAuthorize
- [ ] Custom security expressions for complex rules
- [ ] Principle of least privilege applied
- [ ] Access control tested for all roles
- [ ] Multi-tenancy isolation verified

### Security Configuration

- [ ] CORS properly configured (not *)
- [ ] CSRF protection enabled for stateful sessions
- [ ] Security headers configured
- [ ] Session management configured
- [ ] Authentication entry point customized
- [ ] Access denied handler customized
