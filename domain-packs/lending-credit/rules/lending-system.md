# Lending & Credit System Patterns

Comprehensive patterns for building loan origination, credit scoring, and loan servicing systems in Java/Spring Boot.

---

## 1. Loan Origination Pipeline

The loan lifecycle follows a strict state machine from application to closure.

### Pipeline Stages

```
Application -> Credit Check -> Underwriting -> Approval -> Disbursement -> Servicing -> Closure
```

### State Machine Implementation

```java
public enum LoanStatus {
    APPLICATION_SUBMITTED,
    CREDIT_CHECK_IN_PROGRESS,
    CREDIT_CHECK_PASSED,
    CREDIT_CHECK_FAILED,
    UNDERWRITING_IN_PROGRESS,
    UNDERWRITING_APPROVED,
    UNDERWRITING_DECLINED,
    PENDING_DISBURSEMENT,
    DISBURSED,
    IN_REPAYMENT,
    PAID_OFF,
    DEFAULTED,
    CHARGED_OFF,
    CLOSED
}

@Entity
@Table(name = "loans")
public class Loan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_number", unique = true, nullable = false)
    private String loanNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LoanStatus status;

    @Column(name = "principal_amount", precision = 19, scale = 4)
    private BigDecimal principalAmount;

    @Column(name = "interest_rate", precision = 8, scale = 6)
    private BigDecimal interestRate;

    @Column(name = "term_months")
    private Integer termMonths;

    @Column(name = "credit_score")
    private Integer creditScore;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "borrower_id")
    private Borrower borrower;

    @Column(name = "originated_at")
    private LocalDateTime originatedAt;

    @Column(name = "disbursed_at")
    private LocalDateTime disbursedAt;

    @Column(name = "maturity_date")
    private LocalDate maturityDate;
}

@Service
@Transactional
@RequiredArgsConstructor
public class LoanStateMachine {

    private final LoanRepository loanRepository;
    private final LoanEventPublisher eventPublisher;

    private static final Map<LoanStatus, Set<LoanStatus>> VALID_TRANSITIONS = Map.of(
        LoanStatus.APPLICATION_SUBMITTED, Set.of(LoanStatus.CREDIT_CHECK_IN_PROGRESS),
        LoanStatus.CREDIT_CHECK_IN_PROGRESS, Set.of(LoanStatus.CREDIT_CHECK_PASSED, LoanStatus.CREDIT_CHECK_FAILED),
        LoanStatus.CREDIT_CHECK_PASSED, Set.of(LoanStatus.UNDERWRITING_IN_PROGRESS),
        LoanStatus.UNDERWRITING_IN_PROGRESS, Set.of(LoanStatus.UNDERWRITING_APPROVED, LoanStatus.UNDERWRITING_DECLINED),
        LoanStatus.UNDERWRITING_APPROVED, Set.of(LoanStatus.PENDING_DISBURSEMENT),
        LoanStatus.PENDING_DISBURSEMENT, Set.of(LoanStatus.DISBURSED),
        LoanStatus.DISBURSED, Set.of(LoanStatus.IN_REPAYMENT),
        LoanStatus.IN_REPAYMENT, Set.of(LoanStatus.PAID_OFF, LoanStatus.DEFAULTED),
        LoanStatus.DEFAULTED, Set.of(LoanStatus.CHARGED_OFF, LoanStatus.IN_REPAYMENT)
    );

    public Loan transition(Long loanId, LoanStatus newStatus, String reason) {
        Loan loan = loanRepository.findById(loanId)
            .orElseThrow(() -> new LoanNotFoundException(loanId));

        validateTransition(loan.getStatus(), newStatus);

        LoanStatus previousStatus = loan.getStatus();
        loan.setStatus(newStatus);
        loan.setUpdatedAt(LocalDateTime.now());

        Loan savedLoan = loanRepository.save(loan);

        eventPublisher.publish(new LoanStatusChangedEvent(
            loan.getId(),
            previousStatus,
            newStatus,
            reason
        ));

        return savedLoan;
    }

    private void validateTransition(LoanStatus current, LoanStatus target) {
        Set<LoanStatus> validTargets = VALID_TRANSITIONS.getOrDefault(current, Set.of());
        if (!validTargets.contains(target)) {
            throw new InvalidLoanStateTransitionException(current, target);
        }
    }
}
```

---

## 2. Credit Scoring

### FICO Score Integration

```java
@Data
@Builder
public class CreditCheckRequest {
    private String ssn;
    private String firstName;
    private String lastName;
    private LocalDate dateOfBirth;
    private Address currentAddress;
}

@Data
@Builder
public class CreditReport {
    private Integer ficoScore;
    private List<CreditTradeline> tradelines;
    private List<CreditInquiry> inquiries;
    private List<PublicRecord> publicRecords;
    private BigDecimal totalDebt;
    private BigDecimal availableCredit;
    private Integer accountsInGoodStanding;
    private Integer delinquentAccounts;
    private LocalDateTime reportDate;
}

@Service
@RequiredArgsConstructor
public class CreditCheckService {

    private final CreditBureauClient creditBureauClient;
    private final CreditReportRepository reportRepository;

    public CreditReport performCreditCheck(CreditCheckRequest request) {
        // Call credit bureau API (Equifax, Experian, TransUnion)
        CreditBureauResponse response = creditBureauClient.pullCreditReport(request);

        CreditReport report = mapToInternalReport(response);
        reportRepository.save(toEntity(report, request));

        return report;
    }

    /**
     * Calculate debt-to-income ratio.
     * DTI = (Monthly Debt Payments / Gross Monthly Income) * 100
     */
    public BigDecimal calculateDTI(BigDecimal monthlyDebtPayments, BigDecimal grossMonthlyIncome) {
        if (grossMonthlyIncome.compareTo(BigDecimal.ZERO) == 0) {
            throw new IllegalArgumentException("Gross monthly income cannot be zero");
        }
        return monthlyDebtPayments
            .divide(grossMonthlyIncome, 4, RoundingMode.HALF_UP)
            .multiply(new BigDecimal("100"));
    }
}
```

### Risk-Based Pricing

```java
@Service
public class RiskBasedPricingService {

    /**
     * Risk-based pricing: Higher credit risk = Higher interest rate
     */
    public BigDecimal determineInterestRate(Integer ficoScore, BigDecimal dti, LoanProduct product) {
        BigDecimal baseRate = product.getBaseRate();
        BigDecimal riskPremium = calculateRiskPremium(ficoScore, dti);

        return baseRate.add(riskPremium).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal calculateRiskPremium(Integer ficoScore, BigDecimal dti) {
        BigDecimal scorePremium = getScorePremium(ficoScore);
        BigDecimal dtiPremium = getDtiPremium(dti);

        return scorePremium.add(dtiPremium);
    }

    /**
     * FICO Score Premium Tiers:
     * 800-850: 0.00%
     * 740-799: 0.50%
     * 670-739: 1.50%
     * 580-669: 3.00%
     * 300-579: 5.00% (or decline)
     */
    private BigDecimal getScorePremium(Integer ficoScore) {
        if (ficoScore >= 800) return BigDecimal.ZERO;
        if (ficoScore >= 740) return new BigDecimal("0.0050");
        if (ficoScore >= 670) return new BigDecimal("0.0150");
        if (ficoScore >= 580) return new BigDecimal("0.0300");
        return new BigDecimal("0.0500");
    }

    /**
     * DTI Premium:
     * <= 20%: 0.00%
     * 21-35%: 0.25%
     * 36-43%: 0.75%
     * > 43%: Decline (QM threshold)
     */
    private BigDecimal getDtiPremium(BigDecimal dti) {
        if (dti.compareTo(new BigDecimal("20")) <= 0) return BigDecimal.ZERO;
        if (dti.compareTo(new BigDecimal("35")) <= 0) return new BigDecimal("0.0025");
        if (dti.compareTo(new BigDecimal("43")) <= 0) return new BigDecimal("0.0075");
        throw new LoanDeclinedException("DTI exceeds qualified mortgage threshold");
    }
}
```

### Credit Decision Engine

```java
@Service
@RequiredArgsConstructor
public class CreditDecisionEngine {

    private final List<CreditRule> creditRules;

    public CreditDecision evaluate(LoanApplication application, CreditReport creditReport) {
        CreditDecisionContext context = CreditDecisionContext.builder()
            .application(application)
            .creditReport(creditReport)
            .build();

        List<RuleViolation> violations = new ArrayList<>();

        for (CreditRule rule : creditRules) {
            Optional<RuleViolation> violation = rule.evaluate(context);
            violation.ifPresent(violations::add);
        }

        boolean hardDecline = violations.stream()
            .anyMatch(v -> v.getSeverity() == RuleSeverity.HARD_DECLINE);

        if (hardDecline) {
            return CreditDecision.declined(violations);
        }

        boolean manualReview = violations.stream()
            .anyMatch(v -> v.getSeverity() == RuleSeverity.MANUAL_REVIEW);

        if (manualReview) {
            return CreditDecision.manualReview(violations);
        }

        return CreditDecision.approved();
    }
}

public interface CreditRule {
    Optional<RuleViolation> evaluate(CreditDecisionContext context);
}

@Component
public class MinimumFicoScoreRule implements CreditRule {

    private static final int MINIMUM_SCORE = 580;

    @Override
    public Optional<RuleViolation> evaluate(CreditDecisionContext context) {
        Integer score = context.getCreditReport().getFicoScore();

        if (score < MINIMUM_SCORE) {
            return Optional.of(RuleViolation.builder()
                .ruleId("MIN_FICO")
                .message("FICO score below minimum threshold")
                .severity(RuleSeverity.HARD_DECLINE)
                .build());
        }
        return Optional.empty();
    }
}
```

---

## 3. Interest Calculation

### Simple Interest vs Compound Interest

```java
@Service
public class InterestCalculationService {

    /**
     * Simple Interest: I = P * r * t
     * Where:
     *   P = Principal
     *   r = Annual interest rate (decimal)
     *   t = Time in years
     */
    public BigDecimal calculateSimpleInterest(
            BigDecimal principal,
            BigDecimal annualRate,
            int days) {

        BigDecimal dailyRate = annualRate.divide(
            new BigDecimal("365"), 10, RoundingMode.HALF_UP);

        return principal
            .multiply(dailyRate)
            .multiply(new BigDecimal(days))
            .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Compound Interest: A = P * (1 + r/n)^(n*t)
     * Where:
     *   P = Principal
     *   r = Annual interest rate (decimal)
     *   n = Number of compounding periods per year
     *   t = Time in years
     *   A = Final amount (principal + interest)
     */
    public BigDecimal calculateCompoundInterest(
            BigDecimal principal,
            BigDecimal annualRate,
            int compoundingPeriodsPerYear,
            int years) {

        BigDecimal n = new BigDecimal(compoundingPeriodsPerYear);
        BigDecimal t = new BigDecimal(years);

        // (1 + r/n)
        BigDecimal base = BigDecimal.ONE.add(
            annualRate.divide(n, 10, RoundingMode.HALF_UP));

        // (n * t)
        BigDecimal exponent = n.multiply(t);

        // (1 + r/n)^(n*t)
        double compoundFactor = Math.pow(base.doubleValue(), exponent.doubleValue());

        // A = P * compoundFactor
        BigDecimal finalAmount = principal.multiply(
            new BigDecimal(compoundFactor)).setScale(2, RoundingMode.HALF_UP);

        // Interest = A - P
        return finalAmount.subtract(principal);
    }

    /**
     * APR (Annual Percentage Rate):
     * The yearly interest rate including fees, expressed as a percentage.
     * Required disclosure under TILA.
     */
    public BigDecimal calculateAPR(
            BigDecimal loanAmount,
            BigDecimal totalInterest,
            BigDecimal totalFees,
            int termMonths) {

        BigDecimal totalCost = totalInterest.add(totalFees);
        BigDecimal termYears = new BigDecimal(termMonths)
            .divide(new BigDecimal("12"), 10, RoundingMode.HALF_UP);

        return totalCost
            .divide(loanAmount, 10, RoundingMode.HALF_UP)
            .divide(termYears, 10, RoundingMode.HALF_UP)
            .multiply(new BigDecimal("100"))
            .setScale(3, RoundingMode.HALF_UP);
    }

    /**
     * APY (Annual Percentage Yield):
     * The effective annual rate of return accounting for compounding.
     * APY = (1 + r/n)^n - 1
     */
    public BigDecimal calculateAPY(BigDecimal nominalRate, int compoundingPeriods) {
        BigDecimal n = new BigDecimal(compoundingPeriods);
        BigDecimal base = BigDecimal.ONE.add(
            nominalRate.divide(n, 10, RoundingMode.HALF_UP));

        double apy = Math.pow(base.doubleValue(), compoundingPeriods) - 1;

        return new BigDecimal(apy)
            .multiply(new BigDecimal("100"))
            .setScale(3, RoundingMode.HALF_UP);
    }
}
```

### Daily Interest Accrual

```java
@Service
@RequiredArgsConstructor
public class DailyAccrualService {

    private final LoanRepository loanRepository;
    private final AccrualRecordRepository accrualRepository;

    /**
     * Daily accrual calculation for loan servicing.
     * Interest accrues daily on outstanding principal balance.
     */
    @Scheduled(cron = "0 0 1 * * ?") // Run at 1 AM daily
    @Transactional
    public void runDailyAccrual() {
        LocalDate accrualDate = LocalDate.now().minusDays(1);

        List<Loan> activeLoans = loanRepository.findByStatusIn(
            List.of(LoanStatus.IN_REPAYMENT, LoanStatus.DEFAULTED));

        for (Loan loan : activeLoans) {
            accrueInterest(loan, accrualDate);
        }
    }

    private void accrueInterest(Loan loan, LocalDate accrualDate) {
        BigDecimal outstandingPrincipal = calculateOutstandingPrincipal(loan);

        // Daily rate = Annual rate / 365
        BigDecimal dailyRate = loan.getInterestRate()
            .divide(new BigDecimal("365"), 10, RoundingMode.HALF_UP);

        BigDecimal dailyInterest = outstandingPrincipal
            .multiply(dailyRate)
            .setScale(6, RoundingMode.HALF_UP);

        AccrualRecord record = AccrualRecord.builder()
            .loanId(loan.getId())
            .accrualDate(accrualDate)
            .principalBalance(outstandingPrincipal)
            .dailyRate(dailyRate)
            .accruedInterest(dailyInterest)
            .build();

        accrualRepository.save(record);
    }
}
```

---

## 4. Payment Schedule & Amortization

### Monthly Payment Calculation

```java
@Service
public class AmortizationService {

    /**
     * Calculate monthly payment using the amortization formula:
     * M = P * [r(1+r)^n] / [(1+r)^n - 1]
     *
     * Where:
     *   M = Monthly payment
     *   P = Principal loan amount
     *   r = Monthly interest rate (annual rate / 12)
     *   n = Number of payments (term in months)
     */
    public BigDecimal calculateMonthlyPayment(
            BigDecimal principal,
            BigDecimal annualRate,
            int termMonths) {

        if (annualRate.compareTo(BigDecimal.ZERO) == 0) {
            // Zero interest loan - simple division
            return principal.divide(
                new BigDecimal(termMonths), 2, RoundingMode.HALF_UP);
        }

        BigDecimal monthlyRate = annualRate.divide(
            new BigDecimal("12"), 10, RoundingMode.HALF_UP);

        // (1 + r)^n
        BigDecimal onePlusR = BigDecimal.ONE.add(monthlyRate);
        BigDecimal compoundFactor = BigDecimal.valueOf(
            Math.pow(onePlusR.doubleValue(), termMonths));

        // r * (1+r)^n
        BigDecimal numerator = monthlyRate.multiply(compoundFactor);

        // (1+r)^n - 1
        BigDecimal denominator = compoundFactor.subtract(BigDecimal.ONE);

        // M = P * numerator / denominator
        return principal
            .multiply(numerator)
            .divide(denominator, 2, RoundingMode.HALF_UP);
    }

    /**
     * Generate full amortization schedule showing principal vs interest breakdown.
     */
    public List<AmortizationEntry> generateAmortizationSchedule(
            BigDecimal principal,
            BigDecimal annualRate,
            int termMonths,
            LocalDate firstPaymentDate) {

        List<AmortizationEntry> schedule = new ArrayList<>();
        BigDecimal monthlyPayment = calculateMonthlyPayment(principal, annualRate, termMonths);
        BigDecimal monthlyRate = annualRate.divide(
            new BigDecimal("12"), 10, RoundingMode.HALF_UP);

        BigDecimal balance = principal;
        LocalDate paymentDate = firstPaymentDate;

        for (int month = 1; month <= termMonths; month++) {
            // Interest portion = Balance * Monthly Rate
            BigDecimal interestPortion = balance
                .multiply(monthlyRate)
                .setScale(2, RoundingMode.HALF_UP);

            // Principal portion = Monthly Payment - Interest
            BigDecimal principalPortion = monthlyPayment.subtract(interestPortion);

            // Handle final payment rounding
            if (month == termMonths) {
                principalPortion = balance;
                monthlyPayment = principalPortion.add(interestPortion);
            }

            balance = balance.subtract(principalPortion);

            AmortizationEntry entry = AmortizationEntry.builder()
                .paymentNumber(month)
                .paymentDate(paymentDate)
                .paymentAmount(monthlyPayment)
                .principalPortion(principalPortion)
                .interestPortion(interestPortion)
                .remainingBalance(balance.max(BigDecimal.ZERO))
                .build();

            schedule.add(entry);
            paymentDate = paymentDate.plusMonths(1);
        }

        return schedule;
    }

    /**
     * Calculate early payoff amount (principal + accrued interest).
     */
    public BigDecimal calculateEarlyPayoffAmount(Loan loan, LocalDate payoffDate) {
        BigDecimal outstandingPrincipal = calculateOutstandingPrincipal(loan);
        BigDecimal accruedInterest = calculateAccruedInterest(loan, payoffDate);

        return outstandingPrincipal.add(accruedInterest)
            .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Calculate late fee based on payment amount and days overdue.
     */
    public BigDecimal calculateLateFee(
            BigDecimal paymentAmount,
            int daysOverdue,
            BigDecimal lateFeePercentage,
            BigDecimal minimumLateFee,
            BigDecimal maximumLateFee) {

        if (daysOverdue <= 0) {
            return BigDecimal.ZERO;
        }

        BigDecimal calculatedFee = paymentAmount
            .multiply(lateFeePercentage)
            .setScale(2, RoundingMode.HALF_UP);

        // Apply min/max bounds
        if (calculatedFee.compareTo(minimumLateFee) < 0) {
            return minimumLateFee;
        }
        if (calculatedFee.compareTo(maximumLateFee) > 0) {
            return maximumLateFee;
        }

        return calculatedFee;
    }
}

@Data
@Builder
public class AmortizationEntry {
    private int paymentNumber;
    private LocalDate paymentDate;
    private BigDecimal paymentAmount;
    private BigDecimal principalPortion;
    private BigDecimal interestPortion;
    private BigDecimal remainingBalance;
}
```

---

## 5. Collections & Delinquency

### Delinquency Stages

```java
public enum DelinquencyStage {
    CURRENT(0),           // On time
    DAYS_30(30),          // 1-30 days past due
    DAYS_60(60),          // 31-60 days past due
    DAYS_90(90),          // 61-90 days past due
    DAYS_120(120),        // 91-120 days past due
    DAYS_150_PLUS(150);   // 121+ days past due (pre-charge-off)

    private final int minDaysPastDue;

    DelinquencyStage(int minDaysPastDue) {
        this.minDaysPastDue = minDaysPastDue;
    }
}

@Service
@RequiredArgsConstructor
public class DelinquencyService {

    private final LoanRepository loanRepository;
    private final CollectionActionRepository actionRepository;

    public DelinquencyStage determineDelinquencyStage(int daysPastDue) {
        if (daysPastDue <= 0) return DelinquencyStage.CURRENT;
        if (daysPastDue <= 30) return DelinquencyStage.DAYS_30;
        if (daysPastDue <= 60) return DelinquencyStage.DAYS_60;
        if (daysPastDue <= 90) return DelinquencyStage.DAYS_90;
        if (daysPastDue <= 120) return DelinquencyStage.DAYS_120;
        return DelinquencyStage.DAYS_150_PLUS;
    }

    /**
     * Dunning: Automated collection communication process.
     */
    @Scheduled(cron = "0 0 8 * * ?") // Run at 8 AM daily
    public void processDunning() {
        List<Loan> delinquentLoans = loanRepository.findDelinquentLoans();

        for (Loan loan : delinquentLoans) {
            int daysPastDue = calculateDaysPastDue(loan);
            DelinquencyStage stage = determineDelinquencyStage(daysPastDue);

            executeDunningAction(loan, stage, daysPastDue);
        }
    }

    private void executeDunningAction(Loan loan, DelinquencyStage stage, int daysPastDue) {
        switch (stage) {
            case DAYS_30:
                if (daysPastDue == 5) sendPaymentReminder(loan);
                if (daysPastDue == 15) sendFirstDelinquencyNotice(loan);
                break;
            case DAYS_60:
                if (daysPastDue == 35) sendSecondDelinquencyNotice(loan);
                if (daysPastDue == 45) initiatePhoneContact(loan);
                break;
            case DAYS_90:
                sendDemandLetter(loan);
                break;
            case DAYS_120:
                sendPreChargeOffNotice(loan);
                break;
            case DAYS_150_PLUS:
                evaluateForChargeOff(loan);
                break;
        }
    }

    /**
     * Write-off criteria: Typically 120-180 days past due.
     * Regulatory requirement for unsecured consumer loans.
     */
    public boolean meetsChargeOffCriteria(Loan loan) {
        int daysPastDue = calculateDaysPastDue(loan);

        // Regulatory: Must charge off at 120 days for closed-end consumer loans
        // (FFIEC guidelines)
        return daysPastDue >= 120;
    }

    @Transactional
    public void executeChargeOff(Long loanId) {
        Loan loan = loanRepository.findById(loanId)
            .orElseThrow(() -> new LoanNotFoundException(loanId));

        if (!meetsChargeOffCriteria(loan)) {
            throw new BusinessException("Loan does not meet charge-off criteria");
        }

        BigDecimal chargeOffAmount = calculateOutstandingBalance(loan);

        loan.setStatus(LoanStatus.CHARGED_OFF);
        loan.setChargedOffAt(LocalDateTime.now());
        loan.setChargedOffAmount(chargeOffAmount);

        loanRepository.save(loan);

        // Create charge-off record for accounting
        createChargeOffRecord(loan, chargeOffAmount);
    }
}
```

---

## 6. Regulatory Compliance

### Truth in Lending Act (TILA) - Regulation Z

```java
@Service
public class TilaDisclosureService {

    /**
     * TILA requires disclosure of:
     * 1. APR (Annual Percentage Rate) - cost of credit as yearly rate
     * 2. Finance Charge - total cost of credit in dollars
     * 3. Amount Financed - loan amount minus prepaid finance charges
     * 4. Total of Payments - sum of all scheduled payments
     */
    public TilaDisclosure generateDisclosure(LoanApplication application, LoanTerms terms) {
        BigDecimal amountFinanced = terms.getLoanAmount()
            .subtract(terms.getPrepaidFinanceCharges());

        BigDecimal monthlyPayment = calculateMonthlyPayment(
            amountFinanced, terms.getInterestRate(), terms.getTermMonths());

        BigDecimal totalOfPayments = monthlyPayment
            .multiply(new BigDecimal(terms.getTermMonths()));

        BigDecimal financeCharge = totalOfPayments
            .subtract(amountFinanced);

        BigDecimal apr = calculateAPR(
            amountFinanced,
            financeCharge,
            terms.getTermMonths());

        return TilaDisclosure.builder()
            .apr(apr)
            .financeCharge(financeCharge)
            .amountFinanced(amountFinanced)
            .totalOfPayments(totalOfPayments)
            .paymentSchedule(generatePaymentSchedule(terms))
            .disclosureDate(LocalDate.now())
            .build();
    }
}

/**
 * Equal Credit Opportunity Act (ECOA) - Regulation B
 * Prohibits discrimination in credit decisions.
 */
@Service
public class EcoaComplianceService {

    /**
     * Adverse action notice required within:
     * - 30 days for consumer credit
     * - 90 days for business credit
     */
    public void sendAdverseActionNotice(LoanApplication application, List<DeclineReason> reasons) {
        AdverseActionNotice notice = AdverseActionNotice.builder()
            .applicantName(application.getApplicantName())
            .applicationDate(application.getSubmittedAt().toLocalDate())
            .decisionDate(LocalDate.now())
            .reasons(reasons.stream().limit(4).collect(Collectors.toList())) // ECOA: Max 4 reasons
            .creditBureauUsed(application.getCreditBureauUsed())
            .build();

        notificationService.sendAdverseActionNotice(notice);
    }
}

/**
 * Fair Credit Reporting Act (FCRA)
 * Governs use of consumer credit information.
 */
@Service
public class FcraComplianceService {

    /**
     * Permissible purpose for pulling credit required.
     */
    public boolean hasPermissiblePurpose(CreditPullRequest request) {
        return request.getPurpose() != null &&
            PERMISSIBLE_PURPOSES.contains(request.getPurpose());
    }

    private static final Set<CreditPullPurpose> PERMISSIBLE_PURPOSES = Set.of(
        CreditPullPurpose.CREDIT_TRANSACTION,
        CreditPullPurpose.EMPLOYMENT,
        CreditPullPurpose.INSURANCE_UNDERWRITING,
        CreditPullPurpose.LEGITIMATE_BUSINESS_NEED,
        CreditPullPurpose.COURT_ORDER,
        CreditPullPurpose.CONSUMER_INITIATED
    );

    /**
     * Consumer dispute handling - must investigate within 30 days.
     */
    @Transactional
    public void handleCreditDispute(CreditDispute dispute) {
        // Must acknowledge within 5 business days
        // Must investigate within 30 days
        // Must notify consumer of results within 5 days of completion

        dispute.setStatus(DisputeStatus.UNDER_INVESTIGATION);
        dispute.setDueDate(LocalDate.now().plusDays(30));

        disputeRepository.save(dispute);
        scheduleDisputeInvestigation(dispute);
    }
}
```

---

## Best Practices

### Money Handling

1. **Always use `BigDecimal`** for monetary calculations - never `double` or `float`
2. **Explicit scale and rounding** - specify `RoundingMode.HALF_UP` for financial rounding
3. **Store rates as decimals** - 5.25% stored as `0.0525`
4. **Store amounts with 4 decimal places** minimum for calculations, round to 2 for display

### Compliance

1. **APR disclosure** is legally required before loan closing
2. **Adverse action notices** must be sent within regulatory timeframes
3. **Credit pulls** require documented permissible purpose
4. **Charge-offs** must follow FFIEC timing guidelines

### Security

1. **SSN encryption** at rest and in transit
2. **Audit logging** for all credit pulls and decisions
3. **PII minimization** - only collect what's needed
4. **Access controls** - credit data access should be logged and restricted

---

## Checklist

Before implementing lending features:

- [ ] State machine covers all loan lifecycle states
- [ ] Interest calculations use BigDecimal with explicit rounding
- [ ] APR calculation follows TILA requirements
- [ ] Amortization schedule generates correct principal/interest split
- [ ] Delinquency stages align with regulatory requirements
- [ ] Adverse action notices generated for declines
- [ ] Credit bureau integration has permissible purpose logging
- [ ] Charge-off timing follows FFIEC guidelines
