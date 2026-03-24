# Data Pipeline & Engineering Patterns

Comprehensive guide for building data pipelines with Spring Boot, covering batch processing, stream processing, CDC, and data quality patterns.

---

## 1. ETL vs ELT

### 1.1 When to Use Which

| Aspect | ETL (Extract-Transform-Load) | ELT (Extract-Load-Transform) |
|--------|------------------------------|------------------------------|
| Transform location | Staging server / ETL tool | Target data warehouse |
| Best for | Structured data, OLTP sources | Big data, cloud warehouses |
| Processing power | ETL server (limited) | Warehouse (scalable) |
| Data volume | Small to medium | Large scale |
| Schema changes | Harder (transform logic) | Easier (transform in SQL) |
| Tools | Spring Batch, Talend, Informatica | Snowflake, BigQuery + dbt |

**Use ETL when:**
- Data requires complex transformations before loading
- Source systems have limited bandwidth
- Data cleansing must happen before storage
- Working with traditional RDBMS

**Use ELT when:**
- Target is a modern cloud data warehouse
- Raw data needs to be preserved
- Transformations are SQL-based
- Scalability is a priority

### 1.2 Modern ELT with dbt Concept

```yaml
# dbt project structure
my_dbt_project/
  dbt_project.yml
  models/
    staging/
      stg_orders.sql
      stg_customers.sql
    marts/
      dim_customers.sql
      fct_orders.sql
  tests/
    assert_positive_amounts.sql
```

```sql
-- models/staging/stg_orders.sql
{{ config(materialized='view') }}

SELECT
    id as order_id,
    customer_id,
    order_date,
    CAST(amount as DECIMAL(10,2)) as amount,
    status,
    _loaded_at
FROM {{ source('raw', 'orders') }}
WHERE _loaded_at > COALESCE(
    (SELECT MAX(_loaded_at) FROM {{ this }}),
    '1970-01-01'
)

-- models/marts/fct_orders.sql
{{ config(materialized='incremental', unique_key='order_id') }}

SELECT
    o.order_id,
    o.customer_id,
    c.customer_name,
    c.segment,
    o.order_date,
    o.amount,
    o.status,
    CURRENT_TIMESTAMP as _updated_at
FROM {{ ref('stg_orders') }} o
JOIN {{ ref('dim_customers') }} c ON o.customer_id = c.customer_id

{% if is_incremental() %}
WHERE o._loaded_at > (SELECT MAX(_updated_at) FROM {{ this }})
{% endif %}
```

---

## 2. Batch Processing with Spring Batch

### 2.1 Core Concepts

```
Job
 └── Step 1 (Chunk-oriented)
 │    ├── ItemReader (read chunk)
 │    ├── ItemProcessor (transform)
 │    └── ItemWriter (write chunk)
 │
 └── Step 2 (Tasklet)
      └── Single task execution
```

### 2.2 Full Spring Batch Example

```java
// --- Configuration ---
@Configuration
@EnableBatchProcessing
public class BatchConfig {

    @Bean
    public Job orderProcessingJob(JobRepository jobRepository,
                                  Step extractStep,
                                  Step transformStep,
                                  Step loadStep) {
        return new JobBuilder("orderProcessingJob", jobRepository)
            .incrementer(new RunIdIncrementer())
            .listener(new JobCompletionNotificationListener())
            .start(extractStep)
            .next(transformStep)
            .next(loadStep)
            .build();
    }
}

// --- Step with Chunk Processing ---
@Configuration
@RequiredArgsConstructor
public class OrderProcessingStepConfig {

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;

    @Bean
    public Step processOrdersStep(ItemReader<OrderRecord> reader,
                                  ItemProcessor<OrderRecord, ProcessedOrder> processor,
                                  ItemWriter<ProcessedOrder> writer) {
        return new StepBuilder("processOrdersStep", jobRepository)
            .<OrderRecord, ProcessedOrder>chunk(100, transactionManager)
            .reader(reader)
            .processor(processor)
            .writer(writer)
            .faultTolerant()
            .skipLimit(10)
            .skip(ValidationException.class)
            .retryLimit(3)
            .retry(TransientDataAccessException.class)
            .listener(new ChunkCountListener())
            .build();
    }

    // --- Reader: JDBC Paging ---
    @Bean
    @StepScope
    public JdbcPagingItemReader<OrderRecord> orderReader(
            @Value("#{jobParameters['startDate']}") String startDate) {

        Map<String, Object> params = new HashMap<>();
        params.put("startDate", LocalDate.parse(startDate));

        return new JdbcPagingItemReaderBuilder<OrderRecord>()
            .name("orderReader")
            .dataSource(dataSource)
            .selectClause("SELECT id, customer_id, amount, status, created_at")
            .fromClause("FROM orders")
            .whereClause("WHERE created_at >= :startDate AND processed = false")
            .sortKeys(Map.of("id", Order.ASCENDING))
            .parameterValues(params)
            .pageSize(100)
            .rowMapper(new OrderRecordRowMapper())
            .build();
    }

    // --- Processor: Transform ---
    @Bean
    public ItemProcessor<OrderRecord, ProcessedOrder> orderProcessor() {
        return order -> {
            // Validation
            if (order.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new ValidationException("Invalid amount: " + order.getAmount());
            }

            // Transformation
            return ProcessedOrder.builder()
                .orderId(order.getId())
                .customerId(order.getCustomerId())
                .amount(order.getAmount())
                .tax(calculateTax(order.getAmount()))
                .totalAmount(order.getAmount().add(calculateTax(order.getAmount())))
                .status("PROCESSED")
                .processedAt(LocalDateTime.now())
                .build();
        };
    }

    // --- Writer: JDBC Batch ---
    @Bean
    public JdbcBatchItemWriter<ProcessedOrder> orderWriter() {
        return new JdbcBatchItemWriterBuilder<ProcessedOrder>()
            .dataSource(dataSource)
            .sql("""
                INSERT INTO processed_orders
                (order_id, customer_id, amount, tax, total_amount, status, processed_at)
                VALUES (:orderId, :customerId, :amount, :tax, :totalAmount, :status, :processedAt)
                """)
            .beanMapped()
            .build();
    }
}

// --- Composite Processor (chain multiple processors) ---
@Bean
public CompositeItemProcessor<OrderRecord, ProcessedOrder> compositeProcessor() {
    CompositeItemProcessor<OrderRecord, ProcessedOrder> processor =
        new CompositeItemProcessor<>();

    processor.setDelegates(List.of(
        validationProcessor(),
        enrichmentProcessor(),
        transformProcessor()
    ));

    return processor;
}

// --- Listeners ---
@Component
@Slf4j
public class JobCompletionNotificationListener implements JobExecutionListener {

    @Override
    public void beforeJob(JobExecution jobExecution) {
        log.info("Job started: {} at {}",
                 jobExecution.getJobInstance().getJobName(),
                 jobExecution.getStartTime());
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        if (jobExecution.getStatus() == BatchStatus.COMPLETED) {
            log.info("Job completed successfully. Stats: read={}, written={}, skipped={}",
                     jobExecution.getStepExecutions().stream()
                         .mapToLong(StepExecution::getReadCount).sum(),
                     jobExecution.getStepExecutions().stream()
                         .mapToLong(StepExecution::getWriteCount).sum(),
                     jobExecution.getStepExecutions().stream()
                         .mapToLong(StepExecution::getSkipCount).sum());
        } else {
            log.error("Job failed with status: {}", jobExecution.getStatus());
        }
    }
}
```

### 2.3 Retry and Skip Policies

```java
@Bean
public Step resilientStep() {
    return new StepBuilder("resilientStep", jobRepository)
        .<Input, Output>chunk(100, transactionManager)
        .reader(reader())
        .processor(processor())
        .writer(writer())
        .faultTolerant()
        // Skip configuration
        .skipLimit(100)
        .skip(FlatFileParseException.class)
        .skip(ValidationException.class)
        .noSkip(DataIntegrityViolationException.class)
        // Retry configuration
        .retryLimit(3)
        .retry(DeadlockLoserDataAccessException.class)
        .retry(TransientDataAccessException.class)
        .backOffPolicy(new ExponentialBackOffPolicy()) // 1s, 2s, 4s
        // Skip listener for logging/alerting
        .listener(new SkipListener<Input, Output>() {
            @Override
            public void onSkipInRead(Throwable t) {
                log.warn("Skipped record during read: {}", t.getMessage());
            }
            @Override
            public void onSkipInProcess(Input item, Throwable t) {
                log.warn("Skipped during processing: item={}, error={}", item, t.getMessage());
                // Send to dead letter queue
                deadLetterService.send(item, t);
            }
            @Override
            public void onSkipInWrite(Output item, Throwable t) {
                log.warn("Skipped during write: item={}, error={}", item, t.getMessage());
            }
        })
        .build();
}
```

### 2.4 Partitioning for Parallel Processing

```java
@Configuration
public class PartitionedBatchConfig {

    @Bean
    public Step partitionedStep(Step workerStep, Partitioner partitioner) {
        return new StepBuilder("partitionedStep", jobRepository)
            .partitioner("workerStep", partitioner)
            .step(workerStep)
            .gridSize(10) // Number of partitions
            .taskExecutor(batchTaskExecutor())
            .build();
    }

    @Bean
    public Partitioner dateRangePartitioner() {
        return gridSize -> {
            Map<String, ExecutionContext> partitions = new HashMap<>();

            LocalDate startDate = LocalDate.of(2024, 1, 1);
            LocalDate endDate = LocalDate.now();
            long totalDays = ChronoUnit.DAYS.between(startDate, endDate);
            long daysPerPartition = totalDays / gridSize;

            for (int i = 0; i < gridSize; i++) {
                ExecutionContext context = new ExecutionContext();
                LocalDate partitionStart = startDate.plusDays(i * daysPerPartition);
                LocalDate partitionEnd = (i == gridSize - 1) ?
                    endDate : startDate.plusDays((i + 1) * daysPerPartition - 1);

                context.putString("startDate", partitionStart.toString());
                context.putString("endDate", partitionEnd.toString());
                context.putString("partitionName", "partition" + i);

                partitions.put("partition" + i, context);
            }

            return partitions;
        };
    }

    @Bean
    @StepScope
    public JdbcPagingItemReader<OrderRecord> partitionedReader(
            @Value("#{stepExecutionContext['startDate']}") String startDate,
            @Value("#{stepExecutionContext['endDate']}") String endDate) {

        Map<String, Object> params = new HashMap<>();
        params.put("startDate", LocalDate.parse(startDate));
        params.put("endDate", LocalDate.parse(endDate));

        return new JdbcPagingItemReaderBuilder<OrderRecord>()
            .name("partitionedReader")
            .dataSource(dataSource)
            .selectClause("SELECT *")
            .fromClause("FROM orders")
            .whereClause("WHERE created_at BETWEEN :startDate AND :endDate")
            .sortKeys(Map.of("id", Order.ASCENDING))
            .parameterValues(params)
            .pageSize(1000)
            .rowMapper(new OrderRecordRowMapper())
            .build();
    }

    @Bean
    public TaskExecutor batchTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(10);
        executor.setMaxPoolSize(20);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("batch-");
        return executor;
    }
}
```

---

## 3. Stream Processing

### 3.1 Kafka Streams

```java
@Configuration
@EnableKafkaStreams
public class KafkaStreamsConfig {

    @Bean(name = KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME)
    public KafkaStreamsConfiguration kStreamsConfig() {
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "order-stream-processor");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.String().getClass());
        props.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, JsonSerde.class);
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        props.put(StreamsConfig.NUM_STREAM_THREADS_CONFIG, 4);

        return new KafkaStreamsConfiguration(props);
    }

    @Bean
    public KStream<String, Order> orderStream(StreamsBuilder builder) {
        // Source stream
        KStream<String, Order> orders = builder.stream(
            "orders",
            Consumed.with(Serdes.String(), orderSerde())
        );

        // Branch by order type
        Map<String, KStream<String, Order>> branches = orders
            .split(Named.as("order-"))
            .branch((key, order) -> order.getType().equals("RETAIL"),
                    Branched.as("retail"))
            .branch((key, order) -> order.getType().equals("WHOLESALE"),
                    Branched.as("wholesale"))
            .defaultBranch(Branched.as("other"));

        // Process retail orders
        branches.get("order-retail")
            .mapValues(order -> enrichRetailOrder(order))
            .to("enriched-retail-orders");

        // Join with customer stream
        KTable<String, Customer> customers = builder.table(
            "customers",
            Consumed.with(Serdes.String(), customerSerde())
        );

        KStream<String, EnrichedOrder> enrichedOrders = orders
            .selectKey((key, order) -> order.getCustomerId())
            .join(customers,
                  (order, customer) -> new EnrichedOrder(order, customer),
                  Joined.with(Serdes.String(), orderSerde(), customerSerde()));

        enrichedOrders.to("enriched-orders");

        return orders;
    }
}
```

### 3.2 Stream-Table Duality

```java
@Component
public class StreamTableDuality {

    @Autowired
    private StreamsBuilder builder;

    public void configure() {
        // Stream: Unbounded sequence of events (inserts)
        KStream<String, OrderEvent> orderEvents = builder.stream("order-events");

        // Convert Stream to Table: Latest value per key (changelog)
        KTable<String, Order> ordersTable = orderEvents
            .groupByKey()
            .reduce(
                (oldOrder, newEvent) -> applyEvent(oldOrder, newEvent),
                Materialized.<String, Order, KeyValueStore<Bytes, byte[]>>as("orders-store")
                    .withKeySerde(Serdes.String())
                    .withValueSerde(orderSerde())
            );

        // Convert Table back to Stream: Changes become events
        KStream<String, Order> orderChanges = ordersTable.toStream();
        orderChanges.to("order-snapshots");

        // Interactive Query: Query the table state
        // (access via KafkaStreams.store())
    }

    private Order applyEvent(Order order, OrderEvent event) {
        return switch (event.getType()) {
            case "CREATED" -> event.getOrder();
            case "UPDATED" -> order.merge(event.getChanges());
            case "CANCELLED" -> order.withStatus("CANCELLED");
            default -> order;
        };
    }
}
```

### 3.3 Windowing and Watermarks

```java
@Component
public class WindowedAggregations {

    public void configureWindowedStreams(StreamsBuilder builder) {
        KStream<String, Transaction> transactions = builder.stream("transactions");

        // --- Time Windows with Grace Period (handles late arrivals) ---

        // Tumbling window: Fixed 5-minute buckets
        transactions
            .groupByKey()
            .windowedBy(TimeWindows.ofSizeAndGrace(
                Duration.ofMinutes(5),      // Window size
                Duration.ofMinutes(1)))     // Grace period for late data
            .aggregate(
                TransactionSummary::new,
                (key, txn, summary) -> summary.add(txn),
                Materialized.as("txn-summary-5min")
            )
            .toStream()
            .map((windowedKey, summary) -> KeyValue.pair(
                windowedKey.key(),
                new WindowedSummary(
                    windowedKey.key(),
                    windowedKey.window().startTime(),
                    windowedKey.window().endTime(),
                    summary
                )
            ))
            .to("transaction-summaries");

        // Hopping window: 5-minute window, advancing every minute
        transactions
            .groupByKey()
            .windowedBy(TimeWindows.ofSizeAndGrace(Duration.ofMinutes(5), Duration.ofSeconds(30))
                .advanceBy(Duration.ofMinutes(1)))
            .count()
            .toStream()
            .to("transaction-counts-hopping");

        // Session window: Group by inactivity gap
        transactions
            .groupBy((key, txn) -> txn.getUserId())
            .windowedBy(SessionWindows.ofInactivityGapAndGrace(
                Duration.ofMinutes(10),     // Inactivity gap
                Duration.ofMinutes(2)))     // Grace period
            .count()
            .toStream()
            .to("user-session-counts");
    }
}
```

---

## 4. Data Lake vs Data Warehouse

### 4.1 When to Use Which

| Aspect | Data Lake | Data Warehouse |
|--------|-----------|----------------|
| Data type | Raw, unstructured, semi-structured | Structured, processed |
| Schema | Schema-on-read | Schema-on-write |
| Users | Data scientists, ML engineers | Business analysts, BI |
| Query | Ad-hoc, exploratory | Predefined, optimized |
| Cost | Lower storage cost | Higher (optimized storage) |
| Tools | Spark, Presto, Athena | BigQuery, Snowflake, Redshift |

### 4.2 Medallion Architecture (Bronze/Silver/Gold)

```
Raw Data Sources
       │
       ▼
┌─────────────────┐
│   BRONZE LAYER  │  Raw data as-is, append-only
│   (Raw Zone)    │  - No transformations
│                 │  - Full history preserved
│                 │  - Schema inference
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│   SILVER LAYER  │  Cleaned, validated, deduplicated
│ (Curated Zone)  │  - Data quality applied
│                 │  - Standardized schemas
│                 │  - Joined reference data
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│    GOLD LAYER   │  Business-ready aggregates
│(Consumption Zone)│  - Star schema / dimensional
│                 │  - Pre-aggregated metrics
│                 │  - Optimized for BI
└─────────────────┘
```

```java
// Spring Batch implementation of Medallion Architecture
@Configuration
public class MedallionArchitectureConfig {

    // Bronze: Ingest raw data
    @Bean
    public Job bronzeIngestionJob() {
        return new JobBuilder("bronzeIngestion", jobRepository)
            .start(extractFromSourceStep())    // Extract from API/DB/Files
            .next(loadToBronzeStep())          // Load to S3/HDFS as Parquet
            .build();
    }

    // Silver: Clean and validate
    @Bean
    public Job silverProcessingJob() {
        return new JobBuilder("silverProcessing", jobRepository)
            .start(readBronzeStep())
            .next(deduplicateStep())
            .next(validateSchemaStep())
            .next(applyDataQualityStep())
            .next(writeSilverStep())
            .build();
    }

    // Gold: Aggregate for business
    @Bean
    public Job goldAggregationJob() {
        return new JobBuilder("goldAggregation", jobRepository)
            .start(readSilverStep())
            .next(calculateMetricsStep())      // Daily/weekly aggregates
            .next(buildDimensionsStep())       // Dimension tables
            .next(writeGoldStep())             // Write to warehouse
            .build();
    }
}
```

---

## 5. Change Data Capture (CDC)

### 5.1 Debezium with Kafka Connect

```json
// Debezium MySQL Connector configuration
{
  "name": "mysql-connector",
  "config": {
    "connector.class": "io.debezium.connector.mysql.MySqlConnector",
    "database.hostname": "mysql",
    "database.port": "3306",
    "database.user": "debezium",
    "database.password": "dbz",
    "database.server.id": "184054",
    "database.server.name": "dbserver1",
    "database.include.list": "inventory",
    "table.include.list": "inventory.orders,inventory.customers",
    "database.history.kafka.bootstrap.servers": "kafka:9092",
    "database.history.kafka.topic": "schema-changes.inventory",
    "include.schema.changes": "true",
    "transforms": "unwrap",
    "transforms.unwrap.type": "io.debezium.transforms.ExtractNewRecordState",
    "transforms.unwrap.drop.tombstones": "false",
    "transforms.unwrap.delete.handling.mode": "rewrite"
  }
}
```

### 5.2 CDC Consumer in Spring

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class CDCEventConsumer {

    private final SearchIndexService searchIndexService;
    private final CacheService cacheService;
    private final AnalyticsService analyticsService;

    @KafkaListener(topics = "dbserver1.inventory.orders")
    public void handleOrderCDCEvent(
            @Payload String payload,
            @Header(KafkaHeaders.RECEIVED_KEY) String key) {

        CDCEvent event = parseEvent(payload);

        log.info("CDC event received: operation={}, table={}, key={}",
                 event.getOperation(), event.getTable(), key);

        switch (event.getOperation()) {
            case "c" -> handleCreate(event);  // Create
            case "u" -> handleUpdate(event);  // Update
            case "d" -> handleDelete(event);  // Delete
            case "r" -> handleSnapshot(event); // Read (initial snapshot)
        }
    }

    private void handleCreate(CDCEvent event) {
        Order order = event.getAfter(Order.class);

        // Update search index
        searchIndexService.indexOrder(order);

        // Update cache
        cacheService.put("order:" + order.getId(), order);

        // Send to analytics
        analyticsService.trackOrderCreated(order);
    }

    private void handleUpdate(CDCEvent event) {
        Order before = event.getBefore(Order.class);
        Order after = event.getAfter(Order.class);

        // Update search index
        searchIndexService.updateOrder(after);

        // Invalidate cache
        cacheService.evict("order:" + after.getId());

        // Track changes for analytics
        analyticsService.trackOrderUpdated(before, after);
    }

    private void handleDelete(CDCEvent event) {
        Order deleted = event.getBefore(Order.class);

        // Remove from search index
        searchIndexService.removeOrder(deleted.getId());

        // Invalidate cache
        cacheService.evict("order:" + deleted.getId());
    }
}

@Data
public class CDCEvent {
    private String operation; // c, u, d, r
    private String table;
    private JsonNode before;
    private JsonNode after;
    private Source source;
    private long tsMs;

    public <T> T getBefore(Class<T> clazz) {
        return objectMapper.treeToValue(before, clazz);
    }

    public <T> T getAfter(Class<T> clazz) {
        return objectMapper.treeToValue(after, clazz);
    }
}
```

### 5.3 CDC Use Cases

```java
// Use Case 1: Cache Invalidation
@Component
public class CDCCacheInvalidator {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @KafkaListener(topics = "dbserver1.inventory.products")
    public void invalidateProductCache(CDCEvent event) {
        if ("u".equals(event.getOperation()) || "d".equals(event.getOperation())) {
            String productId = event.getAfter(Product.class).getId();
            redisTemplate.delete("product:" + productId);
            redisTemplate.delete("product:list:*"); // Pattern delete
        }
    }
}

// Use Case 2: Search Index Sync
@Component
public class CDCSearchIndexSync {

    @Autowired
    private ElasticsearchClient elasticsearchClient;

    @KafkaListener(topics = "dbserver1.inventory.products")
    public void syncSearchIndex(CDCEvent event) {
        Product product = event.getAfter(Product.class);

        switch (event.getOperation()) {
            case "c", "u" -> elasticsearchClient.index(i -> i
                .index("products")
                .id(product.getId())
                .document(product));
            case "d" -> elasticsearchClient.delete(d -> d
                .index("products")
                .id(event.getBefore(Product.class).getId()));
        }
    }
}

// Use Case 3: Real-time Analytics
@Component
public class CDCAnalyticsPipeline {

    @Autowired
    private KafkaTemplate<String, AnalyticsEvent> kafkaTemplate;

    @KafkaListener(topics = "dbserver1.sales.orders")
    public void streamToAnalytics(CDCEvent event) {
        if ("c".equals(event.getOperation())) {
            Order order = event.getAfter(Order.class);

            AnalyticsEvent analyticsEvent = AnalyticsEvent.builder()
                .eventType("ORDER_CREATED")
                .timestamp(Instant.ofEpochMilli(event.getTsMs()))
                .dimensions(Map.of(
                    "region", order.getRegion(),
                    "category", order.getCategory(),
                    "channel", order.getChannel()
                ))
                .metrics(Map.of(
                    "amount", order.getAmount(),
                    "quantity", order.getQuantity()
                ))
                .build();

            kafkaTemplate.send("analytics-events", analyticsEvent);
        }
    }
}
```

---

## 6. Data Quality

### 6.1 Schema Validation

```java
@Component
public class SchemaValidator {

    private final SchemaRegistryClient schemaRegistry;
    private final Map<String, Schema> schemas = new ConcurrentHashMap<>();

    public ValidationResult validate(String schemaName, GenericRecord record) {
        Schema schema = schemas.computeIfAbsent(schemaName, this::fetchSchema);

        List<String> errors = new ArrayList<>();

        for (Schema.Field field : schema.getFields()) {
            Object value = record.get(field.name());

            // Null check for required fields
            if (!field.schema().isNullable() && value == null) {
                errors.add("Required field missing: " + field.name());
                continue;
            }

            // Type validation
            if (value != null && !isValidType(value, field.schema())) {
                errors.add("Invalid type for field " + field.name() +
                          ": expected " + field.schema().getType() +
                          ", got " + value.getClass().getSimpleName());
            }
        }

        return new ValidationResult(errors.isEmpty(), errors);
    }
}
```

### 6.2 Data Profiling

```java
@Service
public class DataProfilingService {

    public DataProfile profileDataset(List<Map<String, Object>> records) {
        DataProfile profile = new DataProfile();

        if (records.isEmpty()) {
            return profile;
        }

        Set<String> columns = records.get(0).keySet();

        for (String column : columns) {
            ColumnProfile columnProfile = new ColumnProfile();
            columnProfile.setName(column);

            List<Object> values = records.stream()
                .map(r -> r.get(column))
                .collect(Collectors.toList());

            // Basic stats
            columnProfile.setTotalCount(values.size());
            columnProfile.setNullCount((int) values.stream().filter(Objects::isNull).count());
            columnProfile.setDistinctCount((int) values.stream().filter(Objects::nonNull).distinct().count());
            columnProfile.setNullPercentage(
                (double) columnProfile.getNullCount() / columnProfile.getTotalCount() * 100);

            // Type inference
            columnProfile.setInferredType(inferType(values));

            // Numeric stats
            if (isNumeric(values)) {
                DoubleSummaryStatistics stats = values.stream()
                    .filter(Objects::nonNull)
                    .mapToDouble(v -> ((Number) v).doubleValue())
                    .summaryStatistics();

                columnProfile.setMin(stats.getMin());
                columnProfile.setMax(stats.getMax());
                columnProfile.setMean(stats.getAverage());
            }

            // String stats
            if (isString(values)) {
                IntSummaryStatistics lengthStats = values.stream()
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .mapToInt(String::length)
                    .summaryStatistics();

                columnProfile.setMinLength(lengthStats.getMin());
                columnProfile.setMaxLength(lengthStats.getMax());
            }

            profile.addColumnProfile(columnProfile);
        }

        return profile;
    }
}
```

### 6.3 Dead Letter Queue for Bad Data

```java
@Configuration
public class DeadLetterQueueConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
            new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory());
        factory.setCommonErrorHandler(deadLetterErrorHandler());
        return factory;
    }

    @Bean
    public CommonErrorHandler deadLetterErrorHandler() {
        // Send failed messages to DLQ after 3 retries
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
            kafkaTemplate(),
            (record, ex) -> new TopicPartition(record.topic() + ".DLQ", record.partition())
        );

        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3));
    }
}

@Component
@Slf4j
public class DataPipelineConsumer {

    @Autowired
    private DataValidator validator;

    @Autowired
    private DeadLetterService deadLetterService;

    @KafkaListener(topics = "raw-data")
    public void processData(ConsumerRecord<String, String> record) {
        try {
            RawData data = parseRecord(record);

            ValidationResult result = validator.validate(data);

            if (!result.isValid()) {
                // Send to DLQ with validation errors
                deadLetterService.send(
                    record,
                    new ValidationException(result.getErrors())
                );
                return;
            }

            // Process valid data
            processValidData(data);

        } catch (JsonParseException e) {
            // Malformed data - send to DLQ
            deadLetterService.send(record, e);
        }
    }
}

@Service
@RequiredArgsConstructor
@Slf4j
public class DeadLetterService {

    private final KafkaTemplate<String, DeadLetterRecord> kafkaTemplate;

    public void send(ConsumerRecord<String, String> originalRecord, Exception error) {
        DeadLetterRecord dlr = DeadLetterRecord.builder()
            .originalTopic(originalRecord.topic())
            .originalPartition(originalRecord.partition())
            .originalOffset(originalRecord.offset())
            .originalKey(originalRecord.key())
            .originalValue(originalRecord.value())
            .errorMessage(error.getMessage())
            .errorType(error.getClass().getName())
            .stackTrace(ExceptionUtils.getStackTrace(error))
            .failedAt(Instant.now())
            .retryCount(0)
            .build();

        String dlqTopic = originalRecord.topic() + ".DLQ";
        kafkaTemplate.send(dlqTopic, originalRecord.key(), dlr);

        log.warn("Sent to DLQ: topic={}, key={}, error={}",
                 dlqTopic, originalRecord.key(), error.getMessage());
    }
}
```

---

## 7. Scheduling & Orchestration

### 7.1 Cron Jobs with Spring

```java
@Configuration
@EnableScheduling
public class SchedulingConfig {

    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(10);
        scheduler.setThreadNamePrefix("scheduler-");
        scheduler.setErrorHandler(t -> log.error("Scheduled task error", t));
        return scheduler;
    }
}

@Component
@RequiredArgsConstructor
@Slf4j
public class ScheduledDataPipelines {

    private final JobLauncher jobLauncher;
    private final Job dailyAggregationJob;
    private final Job hourlyIncrementalJob;

    // Run daily at 2 AM
    @Scheduled(cron = "0 0 2 * * ?")
    public void runDailyAggregation() {
        log.info("Starting daily aggregation job");

        JobParameters params = new JobParametersBuilder()
            .addString("date", LocalDate.now().minusDays(1).toString())
            .addLong("timestamp", System.currentTimeMillis())
            .toJobParameters();

        try {
            JobExecution execution = jobLauncher.run(dailyAggregationJob, params);
            log.info("Daily aggregation completed: status={}", execution.getStatus());
        } catch (Exception e) {
            log.error("Daily aggregation failed", e);
            alertService.sendAlert("Daily aggregation job failed: " + e.getMessage());
        }
    }

    // Run every hour at minute 5
    @Scheduled(cron = "0 5 * * * ?")
    public void runHourlyIncremental() {
        log.info("Starting hourly incremental job");

        LocalDateTime now = LocalDateTime.now();
        JobParameters params = new JobParametersBuilder()
            .addString("startTime", now.minusHours(1).toString())
            .addString("endTime", now.toString())
            .addLong("timestamp", System.currentTimeMillis())
            .toJobParameters();

        jobLauncher.run(hourlyIncrementalJob, params);
    }

    // Dynamic scheduling based on condition
    @Scheduled(fixedDelayString = "${pipeline.check.interval:60000}")
    public void checkAndProcessPendingData() {
        int pendingCount = dataRepository.countPendingRecords();

        if (pendingCount > 1000) {
            log.info("Found {} pending records, triggering batch processing", pendingCount);
            runBatchProcessing();
        }
    }
}
```

### 7.2 DAG-Based Workflow (Airflow Concept)

```java
// Simple DAG implementation for Spring
@Data
@Builder
public class DAGNode {
    private String id;
    private String name;
    private Runnable task;
    private List<String> dependsOn;
    private NodeStatus status;

    public enum NodeStatus {
        PENDING, RUNNING, SUCCESS, FAILED, SKIPPED
    }
}

@Service
@Slf4j
public class DAGExecutor {

    private final Map<String, DAGNode> nodes = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Void>> futures = new ConcurrentHashMap<>();

    public void execute(DAG dag) {
        log.info("Executing DAG: {}", dag.getName());

        // Topological sort
        List<DAGNode> sortedNodes = topologicalSort(dag.getNodes());

        for (DAGNode node : sortedNodes) {
            // Wait for dependencies
            List<CompletableFuture<Void>> dependencies = node.getDependsOn().stream()
                .map(futures::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

            CompletableFuture<Void> future = CompletableFuture
                .allOf(dependencies.toArray(new CompletableFuture[0]))
                .thenRunAsync(() -> executeNode(node));

            futures.put(node.getId(), future);
        }

        // Wait for all to complete
        CompletableFuture.allOf(futures.values().toArray(new CompletableFuture[0]))
            .join();

        log.info("DAG execution completed: {}", dag.getName());
    }

    private void executeNode(DAGNode node) {
        log.info("Executing node: {}", node.getName());
        node.setStatus(DAGNode.NodeStatus.RUNNING);

        try {
            node.getTask().run();
            node.setStatus(DAGNode.NodeStatus.SUCCESS);
            log.info("Node completed: {}", node.getName());
        } catch (Exception e) {
            node.setStatus(DAGNode.NodeStatus.FAILED);
            log.error("Node failed: {}", node.getName(), e);
            throw new RuntimeException("Node failed: " + node.getName(), e);
        }
    }
}

// Usage example
@Component
public class OrderPipelineDAG {

    @Autowired
    private DAGExecutor dagExecutor;

    public void runPipeline() {
        DAG dag = DAG.builder()
            .name("order-processing-pipeline")
            .nodes(List.of(
                DAGNode.builder()
                    .id("extract")
                    .name("Extract Orders")
                    .task(this::extractOrders)
                    .dependsOn(List.of())
                    .build(),
                DAGNode.builder()
                    .id("validate")
                    .name("Validate Orders")
                    .task(this::validateOrders)
                    .dependsOn(List.of("extract"))
                    .build(),
                DAGNode.builder()
                    .id("enrich")
                    .name("Enrich Orders")
                    .task(this::enrichOrders)
                    .dependsOn(List.of("validate"))
                    .build(),
                DAGNode.builder()
                    .id("aggregate")
                    .name("Aggregate Metrics")
                    .task(this::aggregateMetrics)
                    .dependsOn(List.of("enrich"))
                    .build(),
                DAGNode.builder()
                    .id("load_warehouse")
                    .name("Load to Warehouse")
                    .task(this::loadToWarehouse)
                    .dependsOn(List.of("enrich"))
                    .build(),
                DAGNode.builder()
                    .id("notify")
                    .name("Send Notifications")
                    .task(this::sendNotifications)
                    .dependsOn(List.of("aggregate", "load_warehouse"))
                    .build()
            ))
            .build();

        dagExecutor.execute(dag);
    }
}
```

---

## Summary

| Pattern | Use Case | Latency | Throughput |
|---------|----------|---------|------------|
| Spring Batch | Large file/DB processing | Minutes-Hours | High |
| Kafka Streams | Real-time transformations | Milliseconds | Very High |
| CDC (Debezium) | Database sync, cache invalidation | Seconds | Medium |
| Scheduled Jobs | Regular aggregations | N/A | Medium |

### Decision Matrix

```
Need real-time? ──Yes──> Kafka Streams or CDC
        │
        No
        │
Processing large files? ──Yes──> Spring Batch
        │
        No
        │
Regular schedule? ──Yes──> Cron + Spring Batch
        │
        No
        │
Event-driven trigger? ──Yes──> Kafka Consumer
```
