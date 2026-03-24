# Healthcare System Patterns

> Healthcare: data sensitivity ngang banking, nhưng thêm layer phức tạp về interoperability và regulations.

---

## 1. HIPAA Compliance (Bắt buộc ở US)

### PHI - Protected Health Information

```
PHI bao gồm (18 loại identifier):
- Tên, địa chỉ, ngày sinh, số điện thoại
- SSN, Medical Record Number
- Health plan beneficiary number
- Biometric identifiers, photos
- Bất kỳ thông tin nào liên kết với sức khỏe + identity
```

### Technical Requirements

```java
// HIPAA Technical Safeguards
@Configuration
public class HIPAASecurityConfig {

    // 1. Access Control: Role-based, minimum necessary
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/patients/**").hasRole("CLINICIAN")
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/billing/**").hasRole("BILLING")
                .anyRequest().authenticated()
            )
            .build();
    }
}

// 2. Encryption at rest for PHI
@Entity
@Table(name = "patients")
public class Patient {
    @Id
    private Long id;

    private String firstName;      // Not PHI alone
    private String lastName;

    @Convert(converter = EncryptedStringConverter.class)
    private String ssn;             // PHI - encrypted

    @Convert(converter = EncryptedStringConverter.class)
    private String medicalRecordNumber;  // PHI - encrypted

    @Convert(converter = EncryptedStringConverter.class)
    private String diagnosis;       // PHI - encrypted

    private LocalDate dateOfBirth;  // PHI when combined with name
}

// 3. Audit Trail - MANDATORY for HIPAA
@Entity
@Table(name = "phi_access_log")
public class PHIAccessLog {
    @Id
    private Long id;
    private Long userId;
    private String userName;
    private String action;           // VIEW, CREATE, UPDATE, EXPORT, PRINT
    private String resourceType;     // Patient, MedicalRecord, Prescription
    private Long resourceId;
    private String accessReason;     // Treatment, Payment, Operations, Research
    private String ipAddress;
    private LocalDateTime accessedAt;
    private boolean breakGlass;      // Emergency access override
}

// 4. Break Glass - Emergency access
@Service
public class BreakGlassService {

    /**
     * Emergency access to patient records outside normal authorization.
     * Logs everything, alerts compliance team.
     */
    public PatientRecord emergencyAccess(Long patientId, Long userId, String reason) {
        // Log the break-glass event
        auditService.logBreakGlass(userId, patientId, reason);

        // Alert compliance team immediately
        alertService.notifyCompliance(
            "Break-glass access: user=%d, patient=%d, reason=%s".formatted(
                userId, patientId, reason)
        );

        // Grant temporary elevated access
        return patientRepo.findById(patientId).orElseThrow();
    }
}
```

### HIPAA Checklist

- [ ] PHI encrypted at rest (AES-256)
- [ ] PHI encrypted in transit (TLS 1.2+)
- [ ] Access logged for all PHI operations
- [ ] Role-based access (minimum necessary principle)
- [ ] Break-glass procedure for emergencies
- [ ] BAA signed with all vendors touching PHI
- [ ] Breach notification within 60 days
- [ ] Data retention policies (typically 6-10 years)
- [ ] Regular security risk assessments

---

## 2. HL7 FHIR (Fast Healthcare Interoperability Resources)

### FHIR là gì?

```
FHIR = REST API standard cho healthcare data exchange.
Giống như OpenAPI cho y tế - mọi system nói cùng "ngôn ngữ".

Core Resources:
- Patient         → Thông tin bệnh nhân
- Practitioner    → Bác sĩ, y tá
- Observation     → Kết quả xét nghiệm, vital signs
- Condition       → Chẩn đoán
- MedicationRequest → Đơn thuốc
- Encounter       → Lượt khám
- Appointment     → Lịch hẹn
- AllergyIntolerance → Dị ứng
```

### FHIR REST API Patterns

```java
// Using HAPI FHIR library (most popular Java FHIR library)

// Maven dependency
// <dependency>
//   <groupId>ca.uhn.hapi.fhir</groupId>
//   <artifactId>hapi-fhir-structures-r4</artifactId>
// </dependency>

@RestController
@RequestMapping("/fhir")
public class PatientFHIRController {

    private final FhirContext fhirContext = FhirContext.forR4();

    // GET /fhir/Patient/123
    @GetMapping("/Patient/{id}")
    public String getPatient(@PathVariable String id) {
        Patient patient = new Patient();
        patient.setId(id);
        patient.addName()
            .setFamily("Smith")
            .addGiven("John");
        patient.setGender(Enumerations.AdministrativeGender.MALE);
        patient.setBirthDate(new Date(1990, 5, 15));

        // Add identifier (MRN)
        patient.addIdentifier()
            .setSystem("http://hospital.example.org/mrn")
            .setValue("MRN-12345");

        return fhirContext.newJsonParser()
            .setPrettyPrint(true)
            .encodeResourceToString(patient);
    }

    // GET /fhir/Patient?name=Smith&birthdate=1990-05-15
    @GetMapping("/Patient")
    public String searchPatients(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String birthdate) {

        Bundle bundle = new Bundle();
        bundle.setType(Bundle.BundleType.SEARCHSET);
        // ... add matching patients to bundle
        return fhirContext.newJsonParser().encodeResourceToString(bundle);
    }
}
```

### FHIR Resource Example (JSON)

```json
{
  "resourceType": "Patient",
  "id": "123",
  "identifier": [{
    "system": "http://hospital.example.org/mrn",
    "value": "MRN-12345"
  }],
  "name": [{
    "family": "Smith",
    "given": ["John", "Michael"]
  }],
  "gender": "male",
  "birthDate": "1990-05-15",
  "address": [{
    "line": ["123 Main St"],
    "city": "Anytown",
    "state": "CA",
    "postalCode": "12345"
  }]
}
```

---

## 3. Medical Code Systems

| System | Purpose | Example |
|--------|---------|---------|
| **ICD-10** | Diagnosis codes | `J06.9` = Acute upper respiratory infection |
| **CPT** | Procedure codes | `99213` = Office visit, established patient |
| **SNOMED CT** | Clinical terminology | `38341003` = Hypertension |
| **LOINC** | Lab test codes | `2339-0` = Glucose in blood |
| **NDC** | Drug codes | `0002-1433-80` = Prozac 20mg |
| **RxNorm** | Normalized drug names | `315246` = Ibuprofen 200mg oral tablet |

```java
@Entity
public class Diagnosis {
    @Id
    private Long id;
    private Long patientId;
    private Long encounterId;

    @Column(name = "icd_code")
    private String icdCode;          // "J06.9"

    @Column(name = "snomed_code")
    private String snomedCode;       // "38341003"

    private String description;      // "Acute upper respiratory infection"

    @Enumerated(EnumType.STRING)
    private DiagnosisStatus status;  // ACTIVE, RESOLVED, RECURRENCE

    private LocalDate onsetDate;
    private LocalDate resolvedDate;
    private Long diagnosedBy;        // Practitioner ID
}
```

---

## 4. Appointment & Scheduling

```java
@Entity
public class Appointment {
    @Id
    private Long id;
    private Long patientId;
    private Long practitionerId;
    private Long locationId;

    @Enumerated(EnumType.STRING)
    private AppointmentStatus status;  // PROPOSED, BOOKED, CHECKED_IN, FULFILLED, CANCELLED, NO_SHOW

    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private int durationMinutes;

    @Enumerated(EnumType.STRING)
    private AppointmentType type;      // ROUTINE, FOLLOW_UP, URGENT, TELEHEALTH

    private String reasonCode;         // ICD or SNOMED code
    private String notes;
}

@Service
public class SchedulingService {

    /**
     * Find available slots for a practitioner.
     * Must account for: existing appointments, blocked time, lunch, buffer between patients.
     */
    public List<TimeSlot> findAvailableSlots(
            Long practitionerId, LocalDate date, int durationMinutes) {

        // 1. Get practitioner's working hours
        Schedule schedule = scheduleRepo.findByPractitionerAndDate(practitionerId, date);

        // 2. Get existing appointments
        List<Appointment> existing = appointmentRepo
            .findByPractitionerAndDate(practitionerId, date);

        // 3. Calculate available gaps
        List<TimeSlot> available = new ArrayList<>();
        LocalDateTime current = schedule.getStartTime();

        for (Appointment apt : existing) {
            if (Duration.between(current, apt.getStartTime()).toMinutes() >= durationMinutes) {
                available.add(new TimeSlot(current, apt.getStartTime()));
            }
            current = apt.getEndTime().plusMinutes(BUFFER_MINUTES);
        }

        // Check remaining time after last appointment
        if (Duration.between(current, schedule.getEndTime()).toMinutes() >= durationMinutes) {
            available.add(new TimeSlot(current, schedule.getEndTime()));
        }

        return available;
    }
}
```

---

## 5. Prescription / E-Prescribing

```java
@Entity
public class Prescription {
    @Id
    private Long id;
    private Long patientId;
    private Long prescriberId;       // Must be licensed practitioner

    // Drug identification
    private String ndcCode;          // National Drug Code
    private String rxNormCode;       // Normalized drug code
    private String drugName;
    private String strength;         // "200mg"
    private String dosageForm;       // "tablet", "capsule", "liquid"

    // Dosage instructions
    private String dosageInstruction; // "Take 1 tablet by mouth twice daily"
    private int quantity;             // 60
    private int refills;              // 0-12
    private int daysSupply;           // 30

    // Safety
    @Column(name = "is_controlled_substance")
    private boolean controlledSubstance;  // Schedule II-V
    private int deaSchedule;              // 2, 3, 4, 5

    @Enumerated(EnumType.STRING)
    private PrescriptionStatus status;    // DRAFT, ACTIVE, COMPLETED, CANCELLED

    private LocalDate writtenDate;
    private LocalDate expirationDate;     // Typically 1 year
}

@Service
public class PrescriptionSafetyService {

    /**
     * Drug interaction check BEFORE dispensing.
     */
    public SafetyCheckResult checkInteractions(Prescription newRx, Long patientId) {
        List<Prescription> activeRx = prescriptionRepo
            .findActiveByPatient(patientId);

        List<DrugInteraction> interactions = new ArrayList<>();

        for (Prescription existing : activeRx) {
            // Check drug-drug interactions
            List<DrugInteraction> found = drugInteractionDb
                .findInteractions(newRx.getRxNormCode(), existing.getRxNormCode());
            interactions.addAll(found);
        }

        // Check allergies
        List<AllergyIntolerance> allergies = allergyRepo.findByPatient(patientId);
        for (AllergyIntolerance allergy : allergies) {
            if (drugAllergyDb.isContraindicated(newRx.getRxNormCode(), allergy.getCode())) {
                interactions.add(DrugInteraction.allergyContraindication(allergy));
            }
        }

        return new SafetyCheckResult(interactions);
    }
}
```

---

## 6. Telehealth Architecture

```
┌──────────┐     ┌───────────┐     ┌──────────────┐
│ Patient   │←───→│ WebRTC    │←───→│ Practitioner │
│ Browser   │     │ Media     │     │ Browser      │
└────┬─────┘     │ Server    │     └──────┬───────┘
     │           └───────────┘            │
     │                                     │
     └────────┐              ┌────────────┘
              │              │
         ┌────▼──────────────▼────┐
         │    API Server           │
         │  - Session management   │
         │  - Chat/notes           │
         │  - Prescription e-sign  │
         │  - Recording consent    │
         └────────────────────────┘
```

### Key Considerations
- **Consent**: Must get patient consent for telehealth + recording
- **State licenses**: Practitioner must be licensed in patient's state
- **Prescribing**: Some states restrict telehealth prescribing (esp. controlled substances)
- **Documentation**: Visit notes must be the same quality as in-person
- **Emergency**: Have protocol for medical emergencies during telehealth

---

## Interview Q&A

**Q: "HIPAA vs GDPR?"**

> HIPAA: US-only, healthcare-specific, covers PHI, requires BAA with vendors, breach notification in 60 days, no explicit consent needed for treatment/payment/operations.
>
> GDPR: EU, all industries, covers all personal data, explicit consent required, right to be forgotten (hard in healthcare!), breach notification in 72 hours.
>
> If system handles both: follow stricter requirement for each aspect.

**Q: "What is FHIR?"**

> FHIR is a REST-based standard for exchanging healthcare data. Think of it as OpenAPI for healthcare. It defines resource types (Patient, Observation, Medication...) and how to CRUD them via REST. Built on modern web standards (JSON, REST, OAuth2), replacing older HL7v2 (pipe-delimited messages).

**Q: "How do you handle interoperability between different hospital systems?"**

> FHIR APIs for data exchange, with:
> 1. Standardized resource formats (Patient, Observation, etc.)
> 2. Standard code systems (ICD-10 for diagnosis, CPT for procedures, LOINC for labs)
> 3. SMART on FHIR for auth (OAuth2 + OpenID Connect for healthcare)
> 4. Subscription resources for real-time notifications between systems
