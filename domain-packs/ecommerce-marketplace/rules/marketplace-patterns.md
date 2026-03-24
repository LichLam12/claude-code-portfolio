# Marketplace-Specific Patterns

Comprehensive guide for building multi-vendor marketplace features using Spring Boot and related technologies.

---

## Multi-Vendor Architecture

### Seller Model

```java
@Entity
@Table(name = "sellers")
public class Seller {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "seller_code", unique = true, nullable = false)
    private String sellerCode;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "business_name", nullable = false)
    private String businessName;

    @Column(name = "legal_name")
    private String legalName;

    @Enumerated(EnumType.STRING)
    @Column(name = "business_type", nullable = false)
    private BusinessType businessType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private SellerStatus status = SellerStatus.PENDING;

    @Embedded
    private SellerAddress businessAddress;

    @Column(name = "tax_id")
    private String taxId;

    @Column(name = "bank_account_number")
    private String bankAccountNumber;

    @Column(name = "bank_routing_number")
    private String bankRoutingNumber;

    @Column(name = "commission_rate", precision = 5, scale = 2)
    private BigDecimal commissionRate;

    @Column(name = "average_rating", precision = 3, scale = 2)
    private BigDecimal averageRating = BigDecimal.ZERO;

    @Column(name = "total_reviews")
    private Integer totalReviews = 0;

    @Column(name = "total_products")
    private Integer totalProducts = 0;

    @Column(name = "total_orders")
    private Integer totalOrders = 0;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "seller", cascade = CascadeType.ALL)
    private List<SellerDocument> documents = new ArrayList<>();
}

public enum SellerStatus {
    PENDING,          // Application submitted
    UNDER_REVIEW,     // Documents being verified
    APPROVED,         // Active seller
    SUSPENDED,        // Temporarily suspended
    TERMINATED        // Permanently removed
}

public enum BusinessType {
    INDIVIDUAL,
    SOLE_PROPRIETORSHIP,
    LLC,
    CORPORATION,
    PARTNERSHIP
}
```

### Seller Onboarding Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class SellerOnboardingService {

    private final SellerRepository sellerRepository;
    private final UserRepository userRepository;
    private final DocumentVerificationService documentService;
    private final SellerEventPublisher eventPublisher;
    private final CommissionService commissionService;

    /**
     * Initiates seller registration.
     */
    @Transactional
    public Seller registerSeller(Long userId, SellerRegistrationRequest request) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User", userId));

        // Check if already a seller
        if (sellerRepository.existsByUserId(userId)) {
            throw new BusinessException("ALREADY_SELLER",
                "User is already registered as a seller");
        }

        // Determine commission rate based on business type
        BigDecimal commissionRate = commissionService.getDefaultRate(
            request.getBusinessType(), request.getCategory());

        Seller seller = Seller.builder()
            .sellerCode(generateSellerCode())
            .user(user)
            .businessName(request.getBusinessName())
            .legalName(request.getLegalName())
            .businessType(request.getBusinessType())
            .businessAddress(request.getBusinessAddress())
            .taxId(request.getTaxId())
            .commissionRate(commissionRate)
            .status(SellerStatus.PENDING)
            .createdAt(LocalDateTime.now())
            .build();

        Seller saved = sellerRepository.save(seller);

        eventPublisher.publish(new SellerRegisteredEvent(saved));

        log.info("Seller registration initiated: {}", saved.getSellerCode());

        return saved;
    }

    /**
     * Submits required documents for verification.
     */
    @Transactional
    public Seller submitDocuments(Long sellerId, List<DocumentUpload> documents) {
        Seller seller = sellerRepository.findById(sellerId)
            .orElseThrow(() -> new ResourceNotFoundException("Seller", sellerId));

        for (DocumentUpload doc : documents) {
            SellerDocument document = SellerDocument.builder()
                .seller(seller)
                .documentType(doc.getType())
                .documentUrl(doc.getUrl())
                .status(DocumentStatus.PENDING)
                .uploadedAt(LocalDateTime.now())
                .build();
            seller.getDocuments().add(document);
        }

        seller.setStatus(SellerStatus.UNDER_REVIEW);

        // Trigger async verification
        documentService.initiateVerification(sellerId);

        return sellerRepository.save(seller);
    }

    /**
     * Approves seller after verification.
     */
    @Transactional
    public Seller approveSeller(Long sellerId, ApprovalRequest request) {
        Seller seller = sellerRepository.findById(sellerId)
            .orElseThrow(() -> new ResourceNotFoundException("Seller", sellerId));

        if (seller.getStatus() != SellerStatus.UNDER_REVIEW) {
            throw new BusinessException("INVALID_STATUS",
                "Seller must be under review to approve");
        }

        seller.setStatus(SellerStatus.APPROVED);
        seller.setVerifiedAt(LocalDateTime.now());

        if (request.getCustomCommissionRate() != null) {
            seller.setCommissionRate(request.getCustomCommissionRate());
        }

        Seller saved = sellerRepository.save(seller);

        eventPublisher.publish(new SellerApprovedEvent(saved));

        log.info("Seller approved: {}", seller.getSellerCode());

        return saved;
    }

    private String generateSellerCode() {
        return "SLR-" + System.currentTimeMillis() % 1000000 +
            ThreadLocalRandom.current().nextInt(100, 999);
    }
}
```

### Product Listing Management

```java
@Entity
@Table(name = "product_listings")
public class ProductListing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seller_id", nullable = false)
    private Seller seller;

    @Column(name = "sku", unique = true, nullable = false)
    private String sku;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", length = 5000)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @Column(name = "brand")
    private String brand;

    @Column(name = "price", precision = 10, scale = 2, nullable = false)
    private BigDecimal price;

    @Column(name = "compare_at_price", precision = 10, scale = 2)
    private BigDecimal compareAtPrice;

    @Column(name = "cost_price", precision = 10, scale = 2)
    private BigDecimal costPrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ListingStatus status = ListingStatus.DRAFT;

    @ElementCollection
    @CollectionTable(name = "product_images")
    private List<String> imageUrls = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "product_attributes")
    @MapKeyColumn(name = "attribute_name")
    @Column(name = "attribute_value")
    private Map<String, String> attributes = new HashMap<>();

    @OneToMany(mappedBy = "listing", cascade = CascadeType.ALL)
    private List<ProductVariant> variants = new ArrayList<>();

    @Column(name = "weight_grams")
    private Integer weightGrams;

    @Column(name = "view_count")
    private Long viewCount = 0L;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Version
    private Long version;
}

public enum ListingStatus {
    DRAFT,           // Not yet submitted
    PENDING_REVIEW,  // Awaiting marketplace approval
    ACTIVE,          // Live and purchasable
    INACTIVE,        // Temporarily hidden by seller
    REJECTED,        // Rejected by marketplace
    ARCHIVED         // Permanently removed
}
```

### Commission and Fee Service

```java
@Service
@RequiredArgsConstructor
public class CommissionService {

    private final CommissionRateRepository rateRepository;
    private final TransactionFeeRepository feeRepository;

    /**
     * Calculates commission and fees for an order.
     */
    public CommissionBreakdown calculateCommission(Order order, Seller seller) {
        BigDecimal orderTotal = order.getSubtotal();

        // Base commission
        BigDecimal commissionRate = seller.getCommissionRate();
        BigDecimal commissionAmount = orderTotal.multiply(commissionRate)
            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        // Category-specific adjustments
        BigDecimal categoryAdjustment = calculateCategoryAdjustment(order, seller);
        commissionAmount = commissionAmount.add(categoryAdjustment);

        // Transaction fee (e.g., payment processing)
        BigDecimal transactionFee = calculateTransactionFee(orderTotal);

        // Calculate seller payout
        BigDecimal sellerPayout = orderTotal
            .subtract(commissionAmount)
            .subtract(transactionFee);

        return CommissionBreakdown.builder()
            .orderTotal(orderTotal)
            .commissionRate(commissionRate)
            .commissionAmount(commissionAmount)
            .categoryAdjustment(categoryAdjustment)
            .transactionFee(transactionFee)
            .sellerPayout(sellerPayout)
            .build();
    }

    /**
     * Gets default commission rate for new sellers.
     */
    public BigDecimal getDefaultRate(BusinessType businessType, Category category) {
        // Base rate varies by category
        BigDecimal baseRate = rateRepository
            .findByCategoryId(category.getId())
            .map(CommissionRate::getRate)
            .orElse(new BigDecimal("15.00")); // Default 15%

        // New sellers may have promotional rates
        return baseRate;
    }

    private BigDecimal calculateTransactionFee(BigDecimal amount) {
        // Example: 2.9% + $0.30 per transaction
        BigDecimal percentageFee = amount.multiply(new BigDecimal("0.029"));
        BigDecimal fixedFee = new BigDecimal("0.30");
        return percentageFee.add(fixedFee).setScale(2, RoundingMode.HALF_UP);
    }
}
```

---

## Search and Discovery

### Elasticsearch Configuration

```java
@Configuration
@EnableElasticsearchRepositories(basePackages = "com.marketplace.search.repository")
public class ElasticsearchConfig {

    @Value("${elasticsearch.host:localhost}")
    private String host;

    @Value("${elasticsearch.port:9200}")
    private int port;

    @Bean
    public RestHighLevelClient elasticsearchClient() {
        RestClientBuilder builder = RestClient.builder(
            new HttpHost(host, port, "http")
        );

        // Connection settings
        builder.setHttpClientConfigCallback(httpClientBuilder ->
            httpClientBuilder
                .setMaxConnTotal(100)
                .setMaxConnPerRoute(50)
        );

        return new RestHighLevelClient(builder);
    }

    @Bean
    public ElasticsearchOperations elasticsearchOperations() {
        return new ElasticsearchRestTemplate(elasticsearchClient());
    }
}
```

### Product Search Document

```java
@Document(indexName = "products")
@Setting(settingPath = "/elasticsearch/product-settings.json")
public class ProductSearchDocument {

    @Id
    private String id;

    @Field(type = FieldType.Long)
    private Long productId;

    @Field(type = FieldType.Text, analyzer = "standard")
    private String title;

    @Field(type = FieldType.Text, analyzer = "standard")
    private String description;

    @Field(type = FieldType.Keyword)
    private String sku;

    @Field(type = FieldType.Keyword)
    private String brand;

    @Field(type = FieldType.Keyword)
    private String category;

    @Field(type = FieldType.Keyword)
    private List<String> categoryPath;  // ["Electronics", "Phones", "Smartphones"]

    @Field(type = FieldType.Double)
    private Double price;

    @Field(type = FieldType.Double)
    private Double originalPrice;

    @Field(type = FieldType.Float)
    private Float rating;

    @Field(type = FieldType.Integer)
    private Integer reviewCount;

    @Field(type = FieldType.Integer)
    private Integer salesCount;

    @Field(type = FieldType.Keyword)
    private String sellerId;

    @Field(type = FieldType.Text)
    private String sellerName;

    @Field(type = FieldType.Boolean)
    private Boolean inStock;

    @Field(type = FieldType.Keyword)
    private List<String> tags;

    @Field(type = FieldType.Nested)
    private List<ProductAttribute> attributes;

    @Field(type = FieldType.Text, analyzer = "autocomplete")
    private String titleAutocomplete;

    @Field(type = FieldType.Date)
    private LocalDateTime createdAt;

    @Field(type = FieldType.Date)
    private LocalDateTime updatedAt;

    @GeoPointField
    private GeoPoint location;  // For local marketplace
}

@Data
@Builder
public class ProductAttribute {
    private String name;
    private String value;
}
```

### Elasticsearch Settings (product-settings.json)

```json
{
  "analysis": {
    "analyzer": {
      "autocomplete": {
        "type": "custom",
        "tokenizer": "autocomplete_tokenizer",
        "filter": ["lowercase", "asciifolding"]
      },
      "autocomplete_search": {
        "type": "custom",
        "tokenizer": "standard",
        "filter": ["lowercase", "asciifolding"]
      }
    },
    "tokenizer": {
      "autocomplete_tokenizer": {
        "type": "edge_ngram",
        "min_gram": 2,
        "max_gram": 20,
        "token_chars": ["letter", "digit"]
      }
    }
  }
}
```

### Product Search Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ProductSearchService {

    private final ElasticsearchOperations elasticsearchOperations;
    private final RestHighLevelClient elasticsearchClient;

    /**
     * Full-text search with faceted filters.
     */
    public SearchResult<ProductSearchDocument> search(ProductSearchRequest request) {
        NativeSearchQueryBuilder queryBuilder = new NativeSearchQueryBuilder();

        // Build main query
        BoolQueryBuilder boolQuery = QueryBuilders.boolQuery();

        // Full-text search on title and description
        if (StringUtils.hasText(request.getQuery())) {
            boolQuery.must(QueryBuilders.multiMatchQuery(request.getQuery())
                .field("title", 3.0f)  // Boost title matches
                .field("description", 1.0f)
                .field("brand", 2.0f)
                .field("tags", 1.5f)
                .type(MultiMatchQueryBuilder.Type.BEST_FIELDS)
                .fuzziness(Fuzziness.AUTO)
            );
        } else {
            boolQuery.must(QueryBuilders.matchAllQuery());
        }

        // Apply filters
        applyFilters(boolQuery, request);

        queryBuilder.withQuery(boolQuery);

        // Add aggregations for facets
        addFacetAggregations(queryBuilder);

        // Sorting
        applySorting(queryBuilder, request.getSortBy(), request.getSortOrder());

        // Pagination
        queryBuilder.withPageable(PageRequest.of(
            request.getPage(),
            request.getSize()
        ));

        // Execute search
        SearchHits<ProductSearchDocument> searchHits = elasticsearchOperations.search(
            queryBuilder.build(), ProductSearchDocument.class);

        // Extract facets
        Map<String, List<FacetValue>> facets = extractFacets(searchHits);

        return SearchResult.<ProductSearchDocument>builder()
            .items(searchHits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .collect(Collectors.toList()))
            .totalCount(searchHits.getTotalHits())
            .facets(facets)
            .page(request.getPage())
            .size(request.getSize())
            .build();
    }

    private void applyFilters(BoolQueryBuilder boolQuery, ProductSearchRequest request) {
        // Category filter
        if (StringUtils.hasText(request.getCategory())) {
            boolQuery.filter(QueryBuilders.termQuery("categoryPath", request.getCategory()));
        }

        // Brand filter
        if (request.getBrands() != null && !request.getBrands().isEmpty()) {
            boolQuery.filter(QueryBuilders.termsQuery("brand", request.getBrands()));
        }

        // Price range filter
        if (request.getMinPrice() != null || request.getMaxPrice() != null) {
            RangeQueryBuilder priceRange = QueryBuilders.rangeQuery("price");
            if (request.getMinPrice() != null) {
                priceRange.gte(request.getMinPrice());
            }
            if (request.getMaxPrice() != null) {
                priceRange.lte(request.getMaxPrice());
            }
            boolQuery.filter(priceRange);
        }

        // Rating filter
        if (request.getMinRating() != null) {
            boolQuery.filter(QueryBuilders.rangeQuery("rating")
                .gte(request.getMinRating()));
        }

        // In stock filter
        if (Boolean.TRUE.equals(request.getInStockOnly())) {
            boolQuery.filter(QueryBuilders.termQuery("inStock", true));
        }

        // Seller filter
        if (request.getSellerId() != null) {
            boolQuery.filter(QueryBuilders.termQuery("sellerId", request.getSellerId()));
        }

        // Attribute filters (nested)
        if (request.getAttributes() != null && !request.getAttributes().isEmpty()) {
            for (Map.Entry<String, List<String>> attr : request.getAttributes().entrySet()) {
                boolQuery.filter(QueryBuilders.nestedQuery(
                    "attributes",
                    QueryBuilders.boolQuery()
                        .must(QueryBuilders.termQuery("attributes.name", attr.getKey()))
                        .must(QueryBuilders.termsQuery("attributes.value", attr.getValue())),
                    ScoreMode.None
                ));
            }
        }
    }

    private void addFacetAggregations(NativeSearchQueryBuilder queryBuilder) {
        // Category facet
        queryBuilder.withAggregations(
            AggregationBuilders.terms("categories")
                .field("category")
                .size(20)
        );

        // Brand facet
        queryBuilder.withAggregations(
            AggregationBuilders.terms("brands")
                .field("brand")
                .size(50)
        );

        // Price range facet
        queryBuilder.withAggregations(
            AggregationBuilders.range("price_ranges")
                .field("price")
                .addRange(0, 25)
                .addRange(25, 50)
                .addRange(50, 100)
                .addRange(100, 200)
                .addUnboundedFrom(200)
        );

        // Rating facet
        queryBuilder.withAggregations(
            AggregationBuilders.range("ratings")
                .field("rating")
                .addRange(4, 5)
                .addRange(3, 4)
                .addRange(2, 3)
                .addRange(1, 2)
        );

        // Nested attribute facets
        queryBuilder.withAggregations(
            AggregationBuilders.nested("attributes_agg", "attributes")
                .subAggregation(
                    AggregationBuilders.terms("names")
                        .field("attributes.name")
                        .size(20)
                        .subAggregation(
                            AggregationBuilders.terms("values")
                                .field("attributes.value")
                                .size(50)
                        )
                )
        );
    }

    /**
     * Autocomplete suggestions.
     */
    public List<AutocompleteSuggestion> autocomplete(String prefix, int limit) {
        NativeSearchQuery query = new NativeSearchQueryBuilder()
            .withQuery(QueryBuilders.matchQuery("titleAutocomplete", prefix)
                .analyzer("autocomplete_search"))
            .withPageable(PageRequest.of(0, limit))
            .build();

        SearchHits<ProductSearchDocument> results = elasticsearchOperations.search(
            query, ProductSearchDocument.class);

        return results.getSearchHits().stream()
            .map(hit -> AutocompleteSuggestion.builder()
                .text(hit.getContent().getTitle())
                .productId(hit.getContent().getProductId())
                .imageUrl(extractFirstImage(hit.getContent()))
                .price(hit.getContent().getPrice())
                .build())
            .distinct()
            .limit(limit)
            .collect(Collectors.toList());
    }
}
```

### Search Request and Response DTOs

```java
@Data
@Builder
public class ProductSearchRequest {
    private String query;
    private String category;
    private List<String> brands;
    private Double minPrice;
    private Double maxPrice;
    private Float minRating;
    private Boolean inStockOnly;
    private String sellerId;
    private Map<String, List<String>> attributes;
    private String sortBy;  // relevance, price, rating, newest, bestselling
    private String sortOrder;  // asc, desc
    private Integer page = 0;
    private Integer size = 20;
}

@Data
@Builder
public class SearchResult<T> {
    private List<T> items;
    private long totalCount;
    private Map<String, List<FacetValue>> facets;
    private int page;
    private int size;

    public int getTotalPages() {
        return (int) Math.ceil((double) totalCount / size);
    }
}

@Data
@Builder
public class FacetValue {
    private String value;
    private String displayName;
    private long count;
    private boolean selected;
}
```

---

## Review and Rating System

### Review Model

```java
@Entity
@Table(name = "reviews")
public class Review {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_item_id")
    private OrderItem orderItem;  // Verified purchase

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "rating", nullable = false)
    private Integer rating;  // 1-5

    @Column(name = "title")
    private String title;

    @Column(name = "content", length = 5000)
    private String content;

    @ElementCollection
    @CollectionTable(name = "review_images")
    private List<String> imageUrls = new ArrayList<>();

    @Column(name = "is_verified_purchase")
    private Boolean verifiedPurchase = false;

    @Column(name = "helpful_count")
    private Integer helpfulCount = 0;

    @Column(name = "not_helpful_count")
    private Integer notHelpfulCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private ReviewStatus status = ReviewStatus.PENDING;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @OneToOne(mappedBy = "review", cascade = CascadeType.ALL)
    private SellerResponse sellerResponse;
}

public enum ReviewStatus {
    PENDING,
    APPROVED,
    REJECTED,
    FLAGGED
}
```

### Rating Aggregate Model

```java
@Entity
@Table(name = "product_ratings")
public class ProductRating {

    @Id
    private Long productId;

    @Column(name = "average_rating", precision = 3, scale = 2)
    private BigDecimal averageRating = BigDecimal.ZERO;

    @Column(name = "weighted_rating", precision = 3, scale = 2)
    private BigDecimal weightedRating = BigDecimal.ZERO;  // Bayesian average

    @Column(name = "total_reviews")
    private Integer totalReviews = 0;

    @Column(name = "verified_reviews")
    private Integer verifiedReviews = 0;

    @Column(name = "one_star_count")
    private Integer oneStarCount = 0;

    @Column(name = "two_star_count")
    private Integer twoStarCount = 0;

    @Column(name = "three_star_count")
    private Integer threeStarCount = 0;

    @Column(name = "four_star_count")
    private Integer fourStarCount = 0;

    @Column(name = "five_star_count")
    private Integer fiveStarCount = 0;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
```

### Review Service with Fraud Detection

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ReviewService {

    private static final BigDecimal GLOBAL_AVERAGE_RATING = new BigDecimal("3.5");
    private static final int MINIMUM_VOTES_FOR_BAYESIAN = 10;

    private final ReviewRepository reviewRepository;
    private final ProductRatingRepository ratingRepository;
    private final OrderItemRepository orderItemRepository;
    private final FraudDetectionService fraudDetectionService;
    private final ReviewEventPublisher eventPublisher;

    /**
     * Submits a new review.
     */
    @Transactional
    public Review submitReview(Long userId, ReviewSubmitRequest request) {
        // Check if user has purchased the product
        Optional<OrderItem> verifiedPurchase = orderItemRepository
            .findCompletedPurchaseByUserAndProduct(userId, request.getProductId());

        // Check for existing review
        if (reviewRepository.existsByUserIdAndProductId(userId, request.getProductId())) {
            throw new BusinessException("ALREADY_REVIEWED",
                "You have already reviewed this product");
        }

        Review review = Review.builder()
            .productId(request.getProductId())
            .userId(userId)
            .orderItemId(verifiedPurchase.map(OrderItem::getId).orElse(null))
            .rating(request.getRating())
            .title(request.getTitle())
            .content(request.getContent())
            .imageUrls(request.getImageUrls())
            .verifiedPurchase(verifiedPurchase.isPresent())
            .status(ReviewStatus.PENDING)
            .createdAt(LocalDateTime.now())
            .build();

        // Run fraud detection
        FraudCheckResult fraudCheck = fraudDetectionService.checkReview(review);
        if (fraudCheck.isSuspicious()) {
            review.setStatus(ReviewStatus.FLAGGED);
            log.warn("Review flagged for fraud: userId={}, productId={}, reasons={}",
                userId, request.getProductId(), fraudCheck.getReasons());
        } else {
            review.setStatus(ReviewStatus.APPROVED);
            review.setApprovedAt(LocalDateTime.now());
        }

        Review saved = reviewRepository.save(review);

        // Update aggregate rating if approved
        if (saved.getStatus() == ReviewStatus.APPROVED) {
            updateProductRating(request.getProductId());
        }

        eventPublisher.publish(new ReviewSubmittedEvent(saved));

        return saved;
    }

    /**
     * Updates aggregate rating using Bayesian average.
     */
    @Transactional
    public void updateProductRating(Long productId) {
        // Get all approved reviews
        List<Review> reviews = reviewRepository
            .findByProductIdAndStatus(productId, ReviewStatus.APPROVED);

        if (reviews.isEmpty()) {
            return;
        }

        // Calculate simple average
        double sum = reviews.stream()
            .mapToInt(Review::getRating)
            .sum();
        BigDecimal simpleAverage = BigDecimal.valueOf(sum / reviews.size())
            .setScale(2, RoundingMode.HALF_UP);

        // Calculate Bayesian weighted average
        // Formula: (v / (v + m)) * R + (m / (v + m)) * C
        // Where: v = number of votes, m = minimum votes, R = average rating, C = global average
        int v = reviews.size();
        int m = MINIMUM_VOTES_FOR_BAYESIAN;
        BigDecimal R = simpleAverage;
        BigDecimal C = GLOBAL_AVERAGE_RATING;

        BigDecimal weightedRating = R.multiply(BigDecimal.valueOf(v))
            .add(C.multiply(BigDecimal.valueOf(m)))
            .divide(BigDecimal.valueOf(v + m), 2, RoundingMode.HALF_UP);

        // Count by star
        Map<Integer, Long> starCounts = reviews.stream()
            .collect(Collectors.groupingBy(Review::getRating, Collectors.counting()));

        ProductRating rating = ratingRepository.findById(productId)
            .orElse(new ProductRating());
        rating.setProductId(productId);
        rating.setAverageRating(simpleAverage);
        rating.setWeightedRating(weightedRating);
        rating.setTotalReviews(reviews.size());
        rating.setVerifiedReviews((int) reviews.stream()
            .filter(Review::getVerifiedPurchase)
            .count());
        rating.setOneStarCount(starCounts.getOrDefault(1, 0L).intValue());
        rating.setTwoStarCount(starCounts.getOrDefault(2, 0L).intValue());
        rating.setThreeStarCount(starCounts.getOrDefault(3, 0L).intValue());
        rating.setFourStarCount(starCounts.getOrDefault(4, 0L).intValue());
        rating.setFiveStarCount(starCounts.getOrDefault(5, 0L).intValue());
        rating.setUpdatedAt(LocalDateTime.now());

        ratingRepository.save(rating);

        log.debug("Updated rating for product {}: avg={}, weighted={}, count={}",
            productId, simpleAverage, weightedRating, reviews.size());
    }
}
```

### Fraud Detection Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class FraudDetectionService {

    private final ReviewRepository reviewRepository;
    private final UserRepository userRepository;

    /**
     * Checks review for potential fraud indicators.
     */
    public FraudCheckResult checkReview(Review review) {
        List<String> suspiciousReasons = new ArrayList<>();

        // Check 1: New account reviewing high-value items
        User user = userRepository.findById(review.getUserId()).orElse(null);
        if (user != null && isNewAccount(user) && !review.getVerifiedPurchase()) {
            suspiciousReasons.add("NEW_ACCOUNT_UNVERIFIED");
        }

        // Check 2: Rapid review submission (same user, short time)
        LocalDateTime oneDayAgo = LocalDateTime.now().minusDays(1);
        long recentReviews = reviewRepository.countByUserIdAndCreatedAtAfter(
            review.getUserId(), oneDayAgo);
        if (recentReviews >= 5) {
            suspiciousReasons.add("HIGH_REVIEW_VELOCITY");
        }

        // Check 3: Similar content to other reviews (copy-paste detection)
        if (hasSimilarContent(review)) {
            suspiciousReasons.add("DUPLICATE_CONTENT");
        }

        // Check 4: Review from same IP as seller
        // (Would need IP tracking - simplified here)

        // Check 5: Extreme rating without content
        if ((review.getRating() == 1 || review.getRating() == 5) &&
            (review.getContent() == null || review.getContent().length() < 20)) {
            suspiciousReasons.add("EXTREME_RATING_NO_DETAIL");
        }

        return FraudCheckResult.builder()
            .suspicious(!suspiciousReasons.isEmpty())
            .reasons(suspiciousReasons)
            .confidenceScore(calculateConfidenceScore(suspiciousReasons))
            .build();
    }

    private boolean isNewAccount(User user) {
        return user.getCreatedAt().isAfter(LocalDateTime.now().minusDays(7));
    }

    private boolean hasSimilarContent(Review review) {
        if (review.getContent() == null || review.getContent().length() < 50) {
            return false;
        }

        // Simplified: check for exact matches
        // In production, use similarity algorithms (Jaccard, cosine similarity)
        return reviewRepository.existsByContentIgnoreCase(review.getContent().trim());
    }

    private double calculateConfidenceScore(List<String> reasons) {
        if (reasons.isEmpty()) return 1.0;

        Map<String, Double> weights = Map.of(
            "NEW_ACCOUNT_UNVERIFIED", 0.2,
            "HIGH_REVIEW_VELOCITY", 0.3,
            "DUPLICATE_CONTENT", 0.4,
            "EXTREME_RATING_NO_DETAIL", 0.15
        );

        double penaltySum = reasons.stream()
            .mapToDouble(r -> weights.getOrDefault(r, 0.1))
            .sum();

        return Math.max(0, 1.0 - penaltySum);
    }
}
```

---

## Recommendation Engine

### Recommendation Models

```java
@Entity
@Table(name = "user_product_interactions")
public class UserProductInteraction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Enumerated(EnumType.STRING)
    @Column(name = "interaction_type", nullable = false)
    private InteractionType type;

    @Column(name = "interaction_weight")
    private Double weight;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}

public enum InteractionType {
    VIEW(1.0),
    ADD_TO_CART(3.0),
    PURCHASE(5.0),
    REVIEW(4.0),
    WISHLIST(2.0);

    private final double defaultWeight;

    InteractionType(double defaultWeight) {
        this.defaultWeight = defaultWeight;
    }

    public double getDefaultWeight() { return defaultWeight; }
}

@Entity
@Table(name = "product_similarities")
public class ProductSimilarity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "similar_product_id", nullable = false)
    private Long similarProductId;

    @Column(name = "similarity_score")
    private Double similarityScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "similarity_type")
    private SimilarityType similarityType;

    @Column(name = "calculated_at")
    private LocalDateTime calculatedAt;
}

public enum SimilarityType {
    COLLABORATIVE,    // Based on user behavior
    CONTENT_BASED,    // Based on product attributes
    CO_PURCHASE       // Frequently bought together
}
```

### Recommendation Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class RecommendationService {

    private final UserProductInteractionRepository interactionRepository;
    private final ProductSimilarityRepository similarityRepository;
    private final ProductRepository productRepository;
    private final RedisTemplate<String, List<Long>> cacheTemplate;

    private static final Duration CACHE_TTL = Duration.ofHours(1);

    /**
     * Gets personalized recommendations for a user.
     * Combines collaborative and content-based filtering.
     */
    public List<ProductRecommendation> getRecommendations(Long userId, int limit) {
        // Check cache first
        String cacheKey = "recommendations:" + userId;
        List<Long> cachedIds = cacheTemplate.opsForValue().get(cacheKey);
        if (cachedIds != null) {
            return fetchProducts(cachedIds);
        }

        // Get user's interaction history
        List<UserProductInteraction> interactions = interactionRepository
            .findByUserIdOrderByCreatedAtDesc(userId);

        if (interactions.isEmpty()) {
            // Cold start: return popular products
            return getPopularProducts(limit);
        }

        // Build user preference vector
        Map<Long, Double> userPreferences = buildPreferenceVector(interactions);

        // Get candidate products using collaborative filtering
        Set<Long> candidates = new HashSet<>();
        candidates.addAll(getCollaborativeRecommendations(userId, userPreferences));
        candidates.addAll(getContentBasedRecommendations(userPreferences));

        // Exclude already purchased/interacted
        Set<Long> interactedProducts = interactions.stream()
            .map(UserProductInteraction::getProductId)
            .collect(Collectors.toSet());
        candidates.removeAll(interactedProducts);

        // Score and rank candidates
        List<ScoredProduct> scoredProducts = candidates.stream()
            .map(productId -> new ScoredProduct(
                productId,
                calculateRelevanceScore(productId, userPreferences)
            ))
            .sorted(Comparator.comparingDouble(ScoredProduct::score).reversed())
            .limit(limit)
            .toList();

        List<Long> recommendedIds = scoredProducts.stream()
            .map(ScoredProduct::productId)
            .toList();

        // Cache results
        cacheTemplate.opsForValue().set(cacheKey, recommendedIds, CACHE_TTL);

        return fetchProducts(recommendedIds);
    }

    /**
     * Collaborative filtering: find similar users and recommend their products.
     */
    private Set<Long> getCollaborativeRecommendations(
            Long userId, Map<Long, Double> userPreferences) {

        // Find users with similar preferences
        List<Long> similarUsers = findSimilarUsers(userId, userPreferences);

        // Get products liked by similar users
        return interactionRepository
            .findTopProductsByUsers(similarUsers, 50)
            .stream()
            .map(UserProductInteraction::getProductId)
            .collect(Collectors.toSet());
    }

    /**
     * Content-based filtering: recommend similar products to what user liked.
     */
    private Set<Long> getContentBasedRecommendations(Map<Long, Double> userPreferences) {
        // Get top products from user preferences
        List<Long> topProducts = userPreferences.entrySet().stream()
            .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
            .limit(10)
            .map(Map.Entry::getKey)
            .toList();

        // Find similar products
        return similarityRepository
            .findSimilarProducts(topProducts, SimilarityType.CONTENT_BASED, 50)
            .stream()
            .map(ProductSimilarity::getSimilarProductId)
            .collect(Collectors.toSet());
    }

    /**
     * "Customers who bought X also bought Y"
     */
    public List<ProductRecommendation> getFrequentlyBoughtTogether(Long productId, int limit) {
        List<ProductSimilarity> coPurchases = similarityRepository
            .findByProductIdAndSimilarityTypeOrderBySimilarityScoreDesc(
                productId, SimilarityType.CO_PURCHASE);

        List<Long> productIds = coPurchases.stream()
            .limit(limit)
            .map(ProductSimilarity::getSimilarProductId)
            .toList();

        return fetchProducts(productIds);
    }

    private Map<Long, Double> buildPreferenceVector(List<UserProductInteraction> interactions) {
        return interactions.stream()
            .collect(Collectors.groupingBy(
                UserProductInteraction::getProductId,
                Collectors.summingDouble(i -> i.getWeight() != null ?
                    i.getWeight() : i.getType().getDefaultWeight())
            ));
    }

    private List<Long> findSimilarUsers(Long userId, Map<Long, Double> userPreferences) {
        // Simplified: find users who interacted with same products
        // In production, use cosine similarity on user vectors
        Set<Long> userProducts = userPreferences.keySet();

        return interactionRepository.findUsersWithSimilarInteractions(
            userId, userProducts, 20);
    }

    private double calculateRelevanceScore(Long productId, Map<Long, Double> userPreferences) {
        // Combine multiple signals
        double similarity = similarityRepository
            .getAverageSimilarity(productId, userPreferences.keySet());
        double popularity = getPopularityScore(productId);
        double recency = getRecencyBoost(productId);

        return (similarity * 0.6) + (popularity * 0.25) + (recency * 0.15);
    }

    private record ScoredProduct(Long productId, double score) {}
}
```

### Co-Purchase Calculation Job

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class CoPurchaseCalculationJob {

    private final OrderItemRepository orderItemRepository;
    private final ProductSimilarityRepository similarityRepository;

    /**
     * Calculates "frequently bought together" relationships.
     * Run daily during low-traffic hours.
     */
    @Scheduled(cron = "0 0 3 * * ?")  // 3 AM daily
    @Transactional
    public void calculateCoPurchases() {
        log.info("Starting co-purchase calculation");

        // Get all orders from last 90 days
        LocalDateTime since = LocalDateTime.now().minusDays(90);
        List<Long> recentOrderIds = orderItemRepository.findOrderIdsSince(since);

        Map<ProductPair, Integer> coPurchaseCounts = new HashMap<>();

        for (Long orderId : recentOrderIds) {
            List<Long> productIds = orderItemRepository.findProductIdsByOrderId(orderId);

            // Generate pairs
            for (int i = 0; i < productIds.size(); i++) {
                for (int j = i + 1; j < productIds.size(); j++) {
                    ProductPair pair = new ProductPair(productIds.get(i), productIds.get(j));
                    coPurchaseCounts.merge(pair, 1, Integer::sum);
                }
            }
        }

        // Normalize and save
        int maxCount = coPurchaseCounts.values().stream()
            .mapToInt(Integer::intValue)
            .max()
            .orElse(1);

        List<ProductSimilarity> similarities = new ArrayList<>();
        for (Map.Entry<ProductPair, Integer> entry : coPurchaseCounts.entrySet()) {
            if (entry.getValue() >= 3) {  // Minimum threshold
                double score = (double) entry.getValue() / maxCount;
                ProductPair pair = entry.getKey();

                // Bidirectional
                similarities.add(createSimilarity(pair.product1(), pair.product2(), score));
                similarities.add(createSimilarity(pair.product2(), pair.product1(), score));
            }
        }

        // Clear old and insert new
        similarityRepository.deleteByType(SimilarityType.CO_PURCHASE);
        similarityRepository.saveAll(similarities);

        log.info("Co-purchase calculation complete: {} pairs", similarities.size() / 2);
    }

    private record ProductPair(Long product1, Long product2) {
        ProductPair {
            // Ensure consistent ordering for deduplication
            if (product1 > product2) {
                Long temp = product1;
                product1 = product2;
                product2 = temp;
            }
        }
    }
}
```

---

## Notification System

### Notification Models

```java
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false)
    private NotificationType type;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "message", length = 2000)
    private String message;

    @Column(name = "data", columnDefinition = "JSON")
    private String data;  // Additional context as JSON

    @ElementCollection
    @CollectionTable(name = "notification_channels")
    @Enumerated(EnumType.STRING)
    private Set<NotificationChannel> channels = new HashSet<>();

    @Column(name = "is_read")
    private Boolean isRead = false;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "scheduled_at")
    private LocalDateTime scheduledAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private NotificationStatus status = NotificationStatus.PENDING;
}

public enum NotificationType {
    ORDER_PLACED,
    ORDER_CONFIRMED,
    ORDER_SHIPPED,
    ORDER_DELIVERED,
    PAYMENT_RECEIVED,
    PAYMENT_FAILED,
    RETURN_APPROVED,
    REFUND_PROCESSED,
    PRICE_DROP,
    BACK_IN_STOCK,
    REVIEW_REMINDER,
    PROMOTION
}

public enum NotificationChannel {
    IN_APP,
    EMAIL,
    PUSH,
    SMS
}

public enum NotificationStatus {
    PENDING,
    SENT,
    DELIVERED,
    FAILED
}
```

### Notification Templates

```java
@Entity
@Table(name = "notification_templates")
public class NotificationTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", unique = true, nullable = false)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false)
    private NotificationChannel channel;

    @Column(name = "subject_template")
    private String subjectTemplate;

    @Column(name = "body_template", length = 10000)
    private String bodyTemplate;

    @Column(name = "is_active")
    private Boolean isActive = true;

    @Column(name = "locale")
    private String locale = "en";
}
```

### Event-Driven Notification Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final NotificationTemplateRepository templateRepository;
    private final UserPreferenceRepository preferenceRepository;
    private final TemplateEngine templateEngine;
    private final Map<NotificationChannel, NotificationSender> senders;

    /**
     * Creates and dispatches notifications based on event.
     */
    @Async
    @TransactionalEventListener
    public void handleOrderEvent(OrderStatusChangedEvent event) {
        NotificationType type = mapToNotificationType(event.getNewStatus());
        if (type == null) return;

        Long userId = event.getUserId();
        UserNotificationPreference prefs = preferenceRepository
            .findByUserId(userId)
            .orElse(UserNotificationPreference.defaultPreferences());

        // Get enabled channels for this notification type
        Set<NotificationChannel> channels = prefs.getEnabledChannels(type);

        // Build notification data
        Map<String, Object> data = buildNotificationData(event);

        for (NotificationChannel channel : channels) {
            try {
                sendNotification(userId, type, channel, data);
            } catch (Exception e) {
                log.error("Failed to send {} notification via {} for user {}",
                    type, channel, userId, e);
            }
        }
    }

    private void sendNotification(Long userId, NotificationType type,
                                  NotificationChannel channel, Map<String, Object> data) {
        // Get template
        NotificationTemplate template = templateRepository
            .findByTypeAndChannel(type, channel)
            .orElseThrow(() -> new IllegalStateException(
                "Template not found for " + type + " via " + channel));

        // Render template
        String subject = renderTemplate(template.getSubjectTemplate(), data);
        String body = renderTemplate(template.getBodyTemplate(), data);

        // Create notification record
        Notification notification = Notification.builder()
            .userId(userId)
            .type(type)
            .title(subject)
            .message(body)
            .data(toJson(data))
            .channels(Set.of(channel))
            .status(NotificationStatus.PENDING)
            .createdAt(LocalDateTime.now())
            .build();

        notification = notificationRepository.save(notification);

        // Send via appropriate channel
        NotificationSender sender = senders.get(channel);
        if (sender != null) {
            try {
                sender.send(notification);
                notification.setStatus(NotificationStatus.SENT);
                notification.setSentAt(LocalDateTime.now());
            } catch (Exception e) {
                notification.setStatus(NotificationStatus.FAILED);
                throw e;
            } finally {
                notificationRepository.save(notification);
            }
        }
    }

    private String renderTemplate(String template, Map<String, Object> data) {
        Context context = new Context();
        context.setVariables(data);
        return templateEngine.process(template, context);
    }

    private Map<String, Object> buildNotificationData(OrderStatusChangedEvent event) {
        return Map.of(
            "orderNumber", event.getOrderNumber(),
            "status", event.getNewStatus().getDisplayName(),
            "trackingNumber", Optional.ofNullable(event.getTrackingNumber()).orElse(""),
            "estimatedDelivery", Optional.ofNullable(event.getEstimatedDelivery())
                .map(d -> d.format(DateTimeFormatter.ISO_LOCAL_DATE))
                .orElse("")
        );
    }
}
```

### Channel-Specific Senders

```java
public interface NotificationSender {
    NotificationChannel getChannel();
    void send(Notification notification) throws NotificationException;
}

@Component
@RequiredArgsConstructor
public class EmailNotificationSender implements NotificationSender {

    private final JavaMailSender mailSender;

    @Value("${notification.email.from}")
    private String fromAddress;

    @Override
    public NotificationChannel getChannel() {
        return NotificationChannel.EMAIL;
    }

    @Override
    public void send(Notification notification) throws NotificationException {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromAddress);
            helper.setTo(getUserEmail(notification.getUserId()));
            helper.setSubject(notification.getTitle());
            helper.setText(notification.getMessage(), true);  // HTML

            mailSender.send(message);
        } catch (Exception e) {
            throw new NotificationException("Email send failed", e);
        }
    }
}

@Component
@RequiredArgsConstructor
public class PushNotificationSender implements NotificationSender {

    private final FirebaseMessaging firebaseMessaging;
    private final DeviceTokenRepository deviceTokenRepository;

    @Override
    public NotificationChannel getChannel() {
        return NotificationChannel.PUSH;
    }

    @Override
    public void send(Notification notification) throws NotificationException {
        List<String> tokens = deviceTokenRepository
            .findActiveTokensByUserId(notification.getUserId());

        if (tokens.isEmpty()) {
            return;
        }

        Message message = Message.builder()
            .setNotification(com.google.firebase.messaging.Notification.builder()
                .setTitle(notification.getTitle())
                .setBody(notification.getMessage())
                .build())
            .putData("type", notification.getType().name())
            .putData("data", notification.getData())
            .addAllTokens(tokens)
            .build();

        try {
            firebaseMessaging.send(message);
        } catch (FirebaseMessagingException e) {
            throw new NotificationException("Push send failed", e);
        }
    }
}
```

---

## Analytics and Reporting

### Metrics Model

```java
@Entity
@Table(name = "daily_metrics")
public class DailyMetrics {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "metric_date", nullable = false)
    private LocalDate metricDate;

    @Column(name = "seller_id")
    private Long sellerId;  // null for marketplace-wide

    // Revenue Metrics
    @Column(name = "gmv", precision = 15, scale = 2)
    private BigDecimal gmv;  // Gross Merchandise Value

    @Column(name = "revenue", precision = 15, scale = 2)
    private BigDecimal revenue;  // Platform revenue (commissions)

    @Column(name = "aov", precision = 10, scale = 2)
    private BigDecimal aov;  // Average Order Value

    // Order Metrics
    @Column(name = "total_orders")
    private Integer totalOrders;

    @Column(name = "completed_orders")
    private Integer completedOrders;

    @Column(name = "cancelled_orders")
    private Integer cancelledOrders;

    @Column(name = "returned_orders")
    private Integer returnedOrders;

    // Conversion Metrics
    @Column(name = "page_views")
    private Long pageViews;

    @Column(name = "unique_visitors")
    private Long uniqueVisitors;

    @Column(name = "add_to_cart_count")
    private Long addToCartCount;

    @Column(name = "checkout_initiated")
    private Long checkoutInitiated;

    @Column(name = "checkout_completed")
    private Long checkoutCompleted;

    @Column(name = "conversion_rate", precision = 5, scale = 4)
    private BigDecimal conversionRate;

    // Product Metrics
    @Column(name = "products_sold")
    private Integer productsSold;

    @Column(name = "unique_products_sold")
    private Integer uniqueProductsSold;

    @Column(name = "new_listings")
    private Integer newListings;

    // Customer Metrics
    @Column(name = "new_customers")
    private Integer newCustomers;

    @Column(name = "returning_customers")
    private Integer returningCustomers;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
```

### Analytics Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class AnalyticsService {

    private final DailyMetricsRepository metricsRepository;
    private final OrderRepository orderRepository;
    private final ProductListingRepository listingRepository;
    private final UserActivityRepository activityRepository;

    /**
     * Gets dashboard metrics for date range.
     */
    @Transactional(readOnly = true)
    public DashboardMetrics getDashboardMetrics(LocalDate startDate, LocalDate endDate,
                                                 Long sellerId) {
        List<DailyMetrics> dailyMetrics = metricsRepository
            .findByDateRangeAndSellerId(startDate, endDate, sellerId);

        // Aggregate metrics
        BigDecimal totalGmv = sumField(dailyMetrics, DailyMetrics::getGmv);
        BigDecimal totalRevenue = sumField(dailyMetrics, DailyMetrics::getRevenue);
        int totalOrders = sumIntField(dailyMetrics, DailyMetrics::getTotalOrders);

        BigDecimal avgAov = totalOrders > 0 ?
            totalGmv.divide(BigDecimal.valueOf(totalOrders), 2, RoundingMode.HALF_UP) :
            BigDecimal.ZERO;

        // Calculate conversion funnel
        long totalVisitors = sumLongField(dailyMetrics, DailyMetrics::getUniqueVisitors);
        long totalCheckouts = sumLongField(dailyMetrics, DailyMetrics::getCheckoutCompleted);
        BigDecimal conversionRate = totalVisitors > 0 ?
            BigDecimal.valueOf(totalCheckouts)
                .divide(BigDecimal.valueOf(totalVisitors), 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100)) :
            BigDecimal.ZERO;

        // Period-over-period comparison
        LocalDate prevStartDate = startDate.minusDays(
            ChronoUnit.DAYS.between(startDate, endDate) + 1);
        LocalDate prevEndDate = startDate.minusDays(1);

        List<DailyMetrics> prevMetrics = metricsRepository
            .findByDateRangeAndSellerId(prevStartDate, prevEndDate, sellerId);

        BigDecimal prevGmv = sumField(prevMetrics, DailyMetrics::getGmv);
        BigDecimal gmvChange = calculatePercentChange(prevGmv, totalGmv);

        return DashboardMetrics.builder()
            .gmv(totalGmv)
            .gmvChange(gmvChange)
            .revenue(totalRevenue)
            .totalOrders(totalOrders)
            .averageOrderValue(avgAov)
            .conversionRate(conversionRate)
            .newCustomers(sumIntField(dailyMetrics, DailyMetrics::getNewCustomers))
            .returningCustomers(sumIntField(dailyMetrics, DailyMetrics::getReturningCustomers))
            .dailyBreakdown(dailyMetrics)
            .build();
    }

    /**
     * Gets seller performance metrics.
     */
    @Transactional(readOnly = true)
    public SellerPerformanceMetrics getSellerPerformance(Long sellerId,
                                                          LocalDate startDate,
                                                          LocalDate endDate) {
        // Order fulfillment metrics
        OrderFulfillmentStats fulfillment = orderRepository
            .getFulfillmentStats(sellerId, startDate, endDate);

        // Rating metrics
        RatingStats ratingStats = getSellerRatingStats(sellerId);

        // Response time (for customer inquiries)
        Duration avgResponseTime = getAverageResponseTime(sellerId);

        // Cancellation and return rates
        BigDecimal cancellationRate = calculateRate(
            fulfillment.getCancelledOrders(),
            fulfillment.getTotalOrders()
        );
        BigDecimal returnRate = calculateRate(
            fulfillment.getReturnedOrders(),
            fulfillment.getCompletedOrders()
        );

        return SellerPerformanceMetrics.builder()
            .sellerId(sellerId)
            .totalOrders(fulfillment.getTotalOrders())
            .completedOrders(fulfillment.getCompletedOrders())
            .onTimeDeliveryRate(fulfillment.getOnTimeRate())
            .cancellationRate(cancellationRate)
            .returnRate(returnRate)
            .averageRating(ratingStats.getAverageRating())
            .totalReviews(ratingStats.getTotalReviews())
            .averageResponseTime(avgResponseTime)
            .performanceScore(calculatePerformanceScore(
                fulfillment, ratingStats, cancellationRate, returnRate))
            .build();
    }

    /**
     * Gets top performing products.
     */
    @Transactional(readOnly = true)
    public List<ProductPerformance> getTopProducts(Long sellerId, int limit,
                                                    LocalDate startDate,
                                                    LocalDate endDate) {
        return orderRepository.getTopProducts(sellerId, startDate, endDate, limit)
            .stream()
            .map(row -> ProductPerformance.builder()
                .productId((Long) row[0])
                .productName((String) row[1])
                .quantitySold(((Number) row[2]).intValue())
                .revenue((BigDecimal) row[3])
                .viewToSaleRate(calculateViewToSaleRate((Long) row[0]))
                .build())
            .collect(Collectors.toList());
    }

    private BigDecimal calculatePercentChange(BigDecimal previous, BigDecimal current) {
        if (previous == null || previous.compareTo(BigDecimal.ZERO) == 0) {
            return current.compareTo(BigDecimal.ZERO) > 0 ?
                new BigDecimal("100") : BigDecimal.ZERO;
        }
        return current.subtract(previous)
            .divide(previous, 4, RoundingMode.HALF_UP)
            .multiply(new BigDecimal("100"));
    }

    private BigDecimal calculatePerformanceScore(OrderFulfillmentStats fulfillment,
                                                  RatingStats ratings,
                                                  BigDecimal cancellationRate,
                                                  BigDecimal returnRate) {
        // Weighted scoring: 100 point scale
        // On-time delivery: 30 points
        // Rating: 30 points
        // Low cancellation: 20 points
        // Low returns: 20 points

        double score = 0;

        score += fulfillment.getOnTimeRate().doubleValue() * 30;
        score += (ratings.getAverageRating().doubleValue() / 5.0) * 30;
        score += (1 - Math.min(cancellationRate.doubleValue(), 1)) * 20;
        score += (1 - Math.min(returnRate.doubleValue(), 1)) * 20;

        return BigDecimal.valueOf(score).setScale(1, RoundingMode.HALF_UP);
    }
}
```

### Metrics Aggregation Job

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class MetricsAggregationJob {

    private final OrderRepository orderRepository;
    private final UserActivityRepository activityRepository;
    private final ProductListingRepository listingRepository;
    private final DailyMetricsRepository metricsRepository;
    private final SellerRepository sellerRepository;

    /**
     * Aggregates daily metrics. Run at end of day.
     */
    @Scheduled(cron = "0 55 23 * * ?")  // 11:55 PM
    @Transactional
    public void aggregateDailyMetrics() {
        LocalDate today = LocalDate.now();
        log.info("Starting daily metrics aggregation for {}", today);

        // Platform-wide metrics
        DailyMetrics platformMetrics = aggregateMetrics(today, null);
        metricsRepository.save(platformMetrics);

        // Per-seller metrics
        List<Long> activeSellerIds = sellerRepository.findActiveSellerIds();
        for (Long sellerId : activeSellerIds) {
            DailyMetrics sellerMetrics = aggregateMetrics(today, sellerId);
            metricsRepository.save(sellerMetrics);
        }

        log.info("Daily metrics aggregation complete for {} sellers", activeSellerIds.size());
    }

    private DailyMetrics aggregateMetrics(LocalDate date, Long sellerId) {
        LocalDateTime startOfDay = date.atStartOfDay();
        LocalDateTime endOfDay = date.plusDays(1).atStartOfDay();

        // Order metrics
        OrderAggregates orderAggs = orderRepository.getAggregates(
            startOfDay, endOfDay, sellerId);

        // Traffic metrics
        TrafficAggregates trafficAggs = activityRepository.getAggregates(
            startOfDay, endOfDay, sellerId);

        // Conversion funnel
        long checkoutCompleted = orderAggs.getTotalOrders();
        BigDecimal conversionRate = trafficAggs.getUniqueVisitors() > 0 ?
            BigDecimal.valueOf(checkoutCompleted)
                .divide(BigDecimal.valueOf(trafficAggs.getUniqueVisitors()),
                    4, RoundingMode.HALF_UP) :
            BigDecimal.ZERO;

        return DailyMetrics.builder()
            .metricDate(date)
            .sellerId(sellerId)
            .gmv(orderAggs.getGmv())
            .revenue(orderAggs.getCommissions())
            .aov(orderAggs.getAov())
            .totalOrders(orderAggs.getTotalOrders())
            .completedOrders(orderAggs.getCompletedOrders())
            .cancelledOrders(orderAggs.getCancelledOrders())
            .returnedOrders(orderAggs.getReturnedOrders())
            .pageViews(trafficAggs.getPageViews())
            .uniqueVisitors(trafficAggs.getUniqueVisitors())
            .addToCartCount(trafficAggs.getAddToCartCount())
            .checkoutInitiated(trafficAggs.getCheckoutInitiated())
            .checkoutCompleted(checkoutCompleted)
            .conversionRate(conversionRate)
            .productsSold(orderAggs.getProductsSold())
            .uniqueProductsSold(orderAggs.getUniqueProductsSold())
            .newListings(listingRepository.countNewListings(startOfDay, endOfDay, sellerId))
            .newCustomers(orderAggs.getNewCustomers())
            .returningCustomers(orderAggs.getReturningCustomers())
            .createdAt(LocalDateTime.now())
            .build();
    }
}
```

---

## Best Practices Summary

### Multi-Vendor
- Implement thorough seller verification
- Use tiered commission structures
- Track seller performance metrics
- Provide seller dashboard with analytics

### Search
- Index products asynchronously
- Use appropriate analyzers for your content
- Implement faceted filtering
- Cache popular searches

### Reviews
- Require purchase verification when possible
- Implement fraud detection
- Use Bayesian averages for fair ranking
- Allow seller responses

### Recommendations
- Combine collaborative and content-based filtering
- Calculate similarities in batch jobs
- Cache recommendations per user
- Handle cold start with popularity

### Notifications
- Use event-driven architecture
- Respect user preferences
- Template-based content
- Multi-channel delivery

### Analytics
- Aggregate metrics daily
- Track conversion funnels
- Calculate seller performance scores
- Enable period-over-period comparison

---

## Checklist

- [ ] Seller onboarding includes document verification
- [ ] Product listings go through approval workflow
- [ ] Commission calculation is accurate and auditable
- [ ] Elasticsearch indexes are kept in sync
- [ ] Faceted search covers key attributes
- [ ] Autocomplete is fast and relevant
- [ ] Review fraud detection catches obvious patterns
- [ ] Bayesian rating prevents manipulation
- [ ] Recommendations update with user behavior
- [ ] Notifications respect user preferences
- [ ] Analytics capture full conversion funnel
- [ ] Seller performance metrics are comprehensive
