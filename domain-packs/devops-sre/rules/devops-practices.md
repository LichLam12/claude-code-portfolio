# DevOps & SRE Practices

> DevOps = Culture + Automation + Measurement + Sharing.
> SRE = "What happens when a software engineer designs an operations team."

---

## 1. CI/CD Pipeline

### GitLab CI Example

```yaml
# .gitlab-ci.yml
stages:
  - build
  - test
  - security
  - deploy-staging
  - deploy-production

variables:
  MAVEN_OPTS: "-Dmaven.repo.local=.m2/repository"

# Cache Maven dependencies
cache:
  paths:
    - .m2/repository/

build:
  stage: build
  image: maven:3.9-eclipse-temurin-17
  script:
    - mvn clean package -DskipTests
  artifacts:
    paths:
      - target/*.jar
    expire_in: 1 hour

unit-test:
  stage: test
  script:
    - mvn test
  artifacts:
    reports:
      junit: target/surefire-reports/TEST-*.xml

integration-test:
  stage: test
  services:
    - mysql:8.0
    - redis:7
  variables:
    MYSQL_DATABASE: testdb
    MYSQL_ROOT_PASSWORD: test
  script:
    - mvn verify -Pintegration-test

security-scan:
  stage: security
  script:
    - mvn org.owasp:dependency-check-maven:check
  artifacts:
    reports:
      dependency_scanning: target/dependency-check-report.json
  allow_failure: true  # Don't block pipeline, but report

deploy-staging:
  stage: deploy-staging
  script:
    - docker build -t $CI_REGISTRY_IMAGE:$CI_COMMIT_SHA .
    - docker push $CI_REGISTRY_IMAGE:$CI_COMMIT_SHA
    - kubectl set image deployment/myapp myapp=$CI_REGISTRY_IMAGE:$CI_COMMIT_SHA -n staging
  environment:
    name: staging
  only:
    - develop

deploy-production:
  stage: deploy-production
  script:
    - kubectl set image deployment/myapp myapp=$CI_REGISTRY_IMAGE:$CI_COMMIT_SHA -n production
  environment:
    name: production
  when: manual  # Require manual approval
  only:
    - main
```

### GitHub Actions Example

```yaml
# .github/workflows/ci.yml
name: CI/CD
on:
  push:
    branches: [main, develop]
  pull_request:
    branches: [main]

jobs:
  build-and-test:
    runs-on: ubuntu-latest
    services:
      mysql:
        image: mysql:8.0
        env:
          MYSQL_DATABASE: testdb
          MYSQL_ROOT_PASSWORD: test
        ports: ['3306:3306']

    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: 'temurin'
          java-version: '17'
          cache: 'maven'

      - name: Build & Test
        run: mvn verify

      - name: Upload coverage
        uses: codecov/codecov-action@v3
```

---

## 2. Docker Best Practices

```dockerfile
# Multi-stage build for Spring Boot
FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline          # Cache dependencies
COPY src ./src
RUN mvn package -DskipTests

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Non-root user (security)
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
USER appuser

# Copy only the jar
COPY --from=builder /app/target/*.jar app.jar

# Health check
HEALTHCHECK --interval=30s --timeout=3s \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

### Docker Compose for Local Dev

```yaml
# docker-compose.yml
version: '3.8'
services:
  app:
    build: .
    ports: ['8080:8080']
    depends_on:
      mysql:
        condition: service_healthy
      redis:
        condition: service_started
    environment:
      SPRING_DATASOURCE_URL: jdbc:mysql://mysql:3306/mydb
      SPRING_REDIS_HOST: redis

  mysql:
    image: mysql:8.0
    environment:
      MYSQL_DATABASE: mydb
      MYSQL_ROOT_PASSWORD: secret
    volumes:
      - mysql_data:/var/lib/mysql
    healthcheck:
      test: mysqladmin ping -h localhost
      interval: 10s
      retries: 5

  redis:
    image: redis:7-alpine
    ports: ['6379:6379']

volumes:
  mysql_data:
```

---

## 3. Kubernetes Essentials

```yaml
# deployment.yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: order-service
spec:
  replicas: 3
  selector:
    matchLabels:
      app: order-service
  template:
    metadata:
      labels:
        app: order-service
    spec:
      containers:
        - name: order-service
          image: registry.example.com/order-service:v1.2.3
          ports:
            - containerPort: 8080

          # Resource limits (ALWAYS set in production)
          resources:
            requests:
              cpu: "250m"
              memory: "512Mi"
            limits:
              cpu: "1000m"
              memory: "1Gi"

          # Health checks
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: 8080
            initialDelaySeconds: 30
            periodSeconds: 10

          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: 8080
            initialDelaySeconds: 10
            periodSeconds: 5

          startupProbe:
            httpGet:
              path: /actuator/health
              port: 8080
            failureThreshold: 30
            periodSeconds: 10

          # Config from ConfigMap/Secret
          envFrom:
            - configMapRef:
                name: order-config
            - secretRef:
                name: order-secrets

---
# HPA - Auto scaling
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: order-service-hpa
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: order-service
  minReplicas: 3
  maxReplicas: 10
  metrics:
    - type: Resource
      resource:
        name: cpu
        target:
          type: Utilization
          averageUtilization: 70
```

---

## 4. Observability (3 Pillars)

### Metrics (Prometheus + Micrometer)

```java
// Spring Boot auto-configures Micrometer with Actuator
// application.yml
management:
  endpoints:
    web:
      exposure:
        include: health, metrics, prometheus
  metrics:
    tags:
      application: order-service
      environment: ${SPRING_PROFILES_ACTIVE}

// Custom metrics
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final MeterRegistry meterRegistry;

    public PaymentResult processPayment(PaymentRequest request) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            PaymentResult result = doProcess(request);

            // Counter: track payment outcomes
            meterRegistry.counter("payments.processed",
                "status", result.getStatus().name(),
                "method", request.getMethod().name()
            ).increment();

            return result;
        } catch (Exception e) {
            meterRegistry.counter("payments.failed",
                "reason", e.getClass().getSimpleName()
            ).increment();
            throw e;
        } finally {
            // Timer: track duration
            sample.stop(meterRegistry.timer("payments.duration",
                "method", request.getMethod().name()
            ));
        }
    }
}
```

### Logging (Structured + Correlation ID)

```java
// Structured logging with correlation ID
@Component
public class CorrelationIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response, FilterChain chain) throws Exception {

        String correlationId = request.getHeader("X-Correlation-ID");
        if (correlationId == null) {
            correlationId = UUID.randomUUID().toString();
        }

        MDC.put("correlationId", correlationId);
        response.setHeader("X-Correlation-ID", correlationId);

        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("correlationId");
        }
    }
}

// logback-spring.xml (JSON format for ELK)
// <encoder class="net.logstash.logback.encoder.LogstashEncoder">
//   <includeMdcKeyName>correlationId</includeMdcKeyName>
// </encoder>

// Usage
log.info("Payment processed: orderId={}, amount={}, method={}",
    orderId, amount, method);
// Output: {"timestamp":"...","level":"INFO","correlationId":"abc-123",
//          "message":"Payment processed: orderId=456, amount=99.99, method=CARD"}
```

### Tracing (OpenTelemetry)

```yaml
# application.yml
management:
  tracing:
    sampling:
      probability: 1.0  # 100% in dev, 10% in prod
  otlp:
    tracing:
      endpoint: http://jaeger:4318/v1/traces
```

---

## 5. SRE Practices

### SLI, SLO, SLA

```
SLI (Service Level Indicator):
  - Availability: % of successful requests
  - Latency: P99 response time
  - Error rate: % of 5xx responses
  - Throughput: requests per second

SLO (Service Level Objective):
  - "99.9% of requests succeed" (allows 43 min downtime/month)
  - "P99 latency < 200ms"
  - "Error rate < 0.1%"

SLA (Service Level Agreement):
  - External commitment with consequences
  - "99.95% uptime or credit 10% of monthly bill"
  - SLA should be LESS strict than SLO (buffer)
```

### Error Budget

```
SLO = 99.9% availability
Error Budget = 100% - 99.9% = 0.1% = 43 minutes/month

If error budget remaining > 50%:
  → Ship features, take risks
  → Move fast

If error budget remaining < 20%:
  → Slow down feature work
  → Focus on reliability

If error budget = 0:
  → FREEZE deployments
  → All hands on reliability
```

### Incident Response

```
Severity Levels:
  SEV1: Complete outage, revenue impact        → Page on-call, all hands
  SEV2: Partial outage, degraded service       → Page on-call
  SEV3: Minor issue, workaround available      → Next business day
  SEV4: Cosmetic, no user impact               → Backlog

Incident Process:
  1. DETECT   → Alert fires (automated monitoring)
  2. TRIAGE   → Assess severity, assign incident commander
  3. MITIGATE → Restore service ASAP (rollback, scale, feature flag off)
  4. RESOLVE  → Root cause fix
  5. REVIEW   → Post-mortem within 48 hours
```

### Post-Mortem Template

```markdown
# Post-Mortem: [Incident Title]
**Date**: YYYY-MM-DD
**Severity**: SEV1/2/3
**Duration**: X hours Y minutes
**Impact**: [Who was affected, how]

## Timeline
| Time | Event |
|------|-------|
| HH:MM | Alert fired |
| HH:MM | On-call paged |
| HH:MM | Root cause identified |
| HH:MM | Mitigation applied |
| HH:MM | Service fully restored |

## Root Cause
[What actually caused the incident]

## What Went Well
- [Monitoring caught it quickly]
- [Runbook was up to date]

## What Went Wrong
- [Rollback took too long]
- [Missing alert for X]

## Action Items
| # | Action | Owner | Due Date | Status |
|---|--------|-------|----------|--------|
| 1 | Add alert for X | @person | Date | TODO |
| 2 | Update runbook | @person | Date | TODO |
| 3 | Add integration test | @person | Date | TODO |

## Lessons Learned
[What should we do differently?]
```

---

## 6. Feature Flags

```java
// Simple feature flag with Spring
@ConfigurationProperties(prefix = "features")
@Data
public class FeatureFlags {
    private boolean newPaymentFlow = false;
    private boolean darkMode = false;
    private int newCheckoutRolloutPercent = 0;  // 0-100
}

@Service
@RequiredArgsConstructor
public class PaymentService {
    private final FeatureFlags features;

    public PaymentResult process(PaymentRequest request) {
        if (features.isNewPaymentFlow()) {
            return newPaymentFlow(request);
        }
        return legacyPaymentFlow(request);
    }
}

// Gradual rollout
@Service
public class RolloutService {
    private final FeatureFlags features;

    public boolean isEnabledForUser(String featureName, Long userId) {
        int rolloutPercent = features.getNewCheckoutRolloutPercent();
        // Deterministic: same user always gets same result
        int userBucket = Math.abs(userId.hashCode() % 100);
        return userBucket < rolloutPercent;
    }
}
```

---

## Interview Q&A

**Q: "Liveness vs Readiness probe?"**

> **Liveness**: "Is the app alive?" If fails → K8s kills and restarts the pod. Use for: deadlock detection, stuck threads.
>
> **Readiness**: "Can the app handle traffic?" If fails → K8s removes from load balancer. Use for: during startup, when DB is down, during maintenance.
>
> Startup probe: Only runs during startup, prevents liveness from killing slow-starting apps.

**Q: "How do you do zero-downtime deployment?"**

> Rolling update (K8s default): Replace pods one by one. Need readiness probes.
>
> Blue-Green: Run 2 identical environments, switch traffic. Instant rollback.
>
> Canary: Route 5% traffic to new version, monitor, then increase. Safer but more complex.
>
> Key: Feature flags + backward-compatible DB migrations + readiness probes.

**Q: "What's your approach to monitoring?"**

> Three pillars: Metrics (Prometheus) for trends, Logs (ELK) for details, Traces (Jaeger) for request flow.
>
> Alert on SLOs, not individual metrics. "Error rate > 1% for 5 minutes" is better than "CPU > 80%".
>
> Every alert should have: runbook link, severity, who to escalate to.
