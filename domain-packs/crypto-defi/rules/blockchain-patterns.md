# Crypto & DeFi Patterns

Comprehensive patterns for building cryptocurrency wallets, blockchain transaction processing, and DeFi integrations with Java/Spring Boot backends.

---

## 1. Wallet Management

### HD Wallet Concepts (BIP-32/39/44)

```
BIP-32: Hierarchical Deterministic Wallets
        - Derive unlimited keys from single seed

BIP-39: Mnemonic Seed Phrases
        - 12/24 word recovery phrases
        - Human-readable backup

BIP-44: Multi-Account Hierarchy
        - Standard derivation paths
        - m/purpose'/coin_type'/account'/change/address_index
        - Example: m/44'/60'/0'/0/0 (first Ethereum address)
```

### Wallet Architecture

```java
/**
 * Hot Wallet: Online, used for daily operations
 * Cold Wallet: Offline, used for long-term storage
 */
public enum WalletType {
    HOT,    // Connected to network, higher risk, faster access
    COLD,   // Air-gapped, lower risk, requires manual intervention
    WARM    // Hybrid: online but with delayed signing (HSM)
}

@Entity
@Table(name = "wallets")
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "wallet_id", unique = true, nullable = false)
    private String walletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private WalletType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BlockchainNetwork network;

    @Column(name = "address", nullable = false)
    private String address;

    @Column(name = "public_key")
    private String publicKey;

    // Never store private keys in database - use HSM or secure vault
    // This is a reference ID to the key in the secure store
    @Column(name = "key_reference")
    private String keyReference;

    @Column(name = "derivation_path")
    private String derivationPath;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "balance", precision = 36, scale = 18)
    private BigDecimal balance;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}

public enum BlockchainNetwork {
    ETHEREUM_MAINNET("1", "ETH"),
    ETHEREUM_GOERLI("5", "ETH"),
    POLYGON("137", "MATIC"),
    BITCOIN_MAINNET("mainnet", "BTC"),
    BITCOIN_TESTNET("testnet", "BTC");

    private final String chainId;
    private final String nativeCurrency;

    // constructor and getters
}
```

### Address Generation Service

```java
@Service
@RequiredArgsConstructor
public class WalletService {

    private final KeyVaultService keyVaultService;
    private final WalletRepository walletRepository;
    private final Web3j web3j;

    /**
     * Generate new wallet address using HD derivation.
     * Private key stored in HSM/Vault, only reference stored in DB.
     */
    @Transactional
    public Wallet createWallet(Long userId, BlockchainNetwork network) {
        // Get master key reference from vault
        String masterKeyRef = keyVaultService.getMasterKeyReference(userId);

        // Determine next derivation index
        int addressIndex = walletRepository.countByUserIdAndNetwork(userId, network);

        // BIP-44 path: m/44'/60'/0'/0/{index} for Ethereum
        String derivationPath = buildDerivationPath(network, addressIndex);

        // Derive key pair in HSM (private key never leaves HSM)
        KeyDerivationResult derivedKey = keyVaultService.deriveKey(
            masterKeyRef, derivationPath);

        // Generate address from public key
        String address = generateAddress(network, derivedKey.getPublicKey());

        Wallet wallet = Wallet.builder()
            .walletId(UUID.randomUUID().toString())
            .type(WalletType.HOT)
            .network(network)
            .address(address)
            .publicKey(derivedKey.getPublicKey())
            .keyReference(derivedKey.getKeyReference())
            .derivationPath(derivationPath)
            .userId(userId)
            .balance(BigDecimal.ZERO)
            .createdAt(LocalDateTime.now())
            .build();

        return walletRepository.save(wallet);
    }

    private String buildDerivationPath(BlockchainNetwork network, int index) {
        int coinType = switch (network) {
            case ETHEREUM_MAINNET, ETHEREUM_GOERLI -> 60;
            case POLYGON -> 60; // Uses same as Ethereum
            case BITCOIN_MAINNET -> 0;
            case BITCOIN_TESTNET -> 1;
        };
        return String.format("m/44'/%d'/0'/0/%d", coinType, index);
    }

    private String generateAddress(BlockchainNetwork network, String publicKey) {
        if (network.getNativeCurrency().equals("ETH") ||
            network.getNativeCurrency().equals("MATIC")) {
            // Ethereum address: last 20 bytes of Keccak-256 hash of public key
            byte[] pubKeyBytes = Numeric.hexStringToByteArray(publicKey);
            byte[] hash = Hash.sha3(pubKeyBytes);
            return "0x" + Numeric.toHexStringNoPrefix(hash).substring(24);
        }
        // Bitcoin address generation would use different algorithm
        throw new UnsupportedOperationException("Network not supported: " + network);
    }
}
```

### Multi-Signature Wallet Pattern

```java
@Entity
@Table(name = "multisig_wallets")
public class MultiSigWallet {

    @Id
    private Long id;

    @Column(name = "contract_address", nullable = false)
    private String contractAddress;

    @Column(name = "required_signatures")
    private int requiredSignatures;  // e.g., 2 of 3

    @Column(name = "total_signers")
    private int totalSigners;

    @OneToMany(mappedBy = "multiSigWallet", cascade = CascadeType.ALL)
    private List<MultiSigSigner> signers;
}

@Service
@RequiredArgsConstructor
public class MultiSigService {

    /**
     * Multi-sig transaction flow:
     * 1. Propose transaction
     * 2. Collect signatures from required signers
     * 3. Execute when threshold met
     */
    @Transactional
    public MultiSigTransaction proposeTransaction(
            String walletAddress,
            TransactionRequest request,
            String proposerAddress) {

        MultiSigWallet wallet = multiSigWalletRepository
            .findByContractAddress(walletAddress)
            .orElseThrow(() -> new WalletNotFoundException(walletAddress));

        validateSigner(wallet, proposerAddress);

        MultiSigTransaction tx = MultiSigTransaction.builder()
            .wallet(wallet)
            .to(request.getTo())
            .value(request.getValue())
            .data(request.getData())
            .nonce(getNextNonce(wallet))
            .status(MultiSigTxStatus.PENDING)
            .proposedBy(proposerAddress)
            .proposedAt(LocalDateTime.now())
            .build();

        return multiSigTxRepository.save(tx);
    }

    @Transactional
    public void addSignature(Long txId, String signerAddress, String signature) {
        MultiSigTransaction tx = multiSigTxRepository.findById(txId)
            .orElseThrow(() -> new TransactionNotFoundException(txId));

        validateSigner(tx.getWallet(), signerAddress);
        verifySignature(tx, signerAddress, signature);

        tx.getSignatures().add(new TxSignature(signerAddress, signature));

        if (tx.getSignatures().size() >= tx.getWallet().getRequiredSignatures()) {
            executeTransaction(tx);
        }
    }
}
```

---

## 2. Transaction Processing

### Transaction Signing Flow

```java
@Service
@RequiredArgsConstructor
public class TransactionService {

    private final Web3j web3j;
    private final KeyVaultService keyVaultService;
    private final TransactionRepository txRepository;
    private final NonceManager nonceManager;

    /**
     * Transaction signing flow:
     * 1. Build raw transaction
     * 2. Sign with private key (in HSM)
     * 3. Broadcast to network
     * 4. Monitor for confirmation
     */
    @Transactional
    public TransactionResult sendTransaction(TransactionRequest request) {
        // 1. Get wallet and validate
        Wallet wallet = walletRepository.findById(request.getFromWalletId())
            .orElseThrow(() -> new WalletNotFoundException(request.getFromWalletId()));

        // 2. Get nonce (critical for preventing replay attacks)
        BigInteger nonce = nonceManager.getNextNonce(wallet.getAddress());

        // 3. Estimate gas
        BigInteger gasLimit = estimateGas(request);
        BigInteger gasPrice = getGasPrice();

        // 4. Build raw transaction
        RawTransaction rawTx = RawTransaction.createTransaction(
            nonce,
            gasPrice,
            gasLimit,
            request.getTo(),
            Convert.toWei(request.getAmount(), Convert.Unit.ETHER).toBigInteger(),
            request.getData() != null ? request.getData() : ""
        );

        // 5. Sign transaction (private key operation in HSM)
        byte[] signedTx = keyVaultService.signTransaction(
            wallet.getKeyReference(),
            rawTx,
            wallet.getNetwork().getChainId()
        );

        // 6. Broadcast to network
        String txHash = broadcastTransaction(signedTx);

        // 7. Save transaction record
        Transaction tx = Transaction.builder()
            .txHash(txHash)
            .fromAddress(wallet.getAddress())
            .toAddress(request.getTo())
            .amount(request.getAmount())
            .gasLimit(gasLimit)
            .gasPrice(gasPrice)
            .nonce(nonce)
            .status(TxStatus.PENDING)
            .createdAt(LocalDateTime.now())
            .build();

        txRepository.save(tx);

        // 8. Start monitoring for confirmation
        scheduleConfirmationMonitor(txHash);

        return TransactionResult.pending(txHash);
    }

    private String broadcastTransaction(byte[] signedTx) {
        String hexValue = Numeric.toHexString(signedTx);
        EthSendTransaction response = web3j
            .ethSendRawTransaction(hexValue)
            .send();

        if (response.hasError()) {
            throw new TransactionBroadcastException(response.getError().getMessage());
        }

        return response.getTransactionHash();
    }
}
```

### Gas Estimation (Ethereum)

```java
@Service
@RequiredArgsConstructor
public class GasService {

    private final Web3j web3j;

    /**
     * Gas estimation strategies:
     * - eth_estimateGas: Simulates transaction
     * - eth_gasPrice: Current network gas price
     * - EIP-1559: maxFeePerGas + maxPriorityFeePerGas
     */
    public GasEstimate estimateGas(TransactionRequest request) {
        // Estimate gas limit
        org.web3j.protocol.core.methods.request.Transaction tx =
            org.web3j.protocol.core.methods.request.Transaction.createFunctionCallTransaction(
                request.getFrom(),
                null, // nonce
                null, // gasPrice
                null, // gasLimit
                request.getTo(),
                request.getData()
            );

        BigInteger gasLimit = web3j.ethEstimateGas(tx).send().getAmountUsed();

        // Add 20% buffer for safety
        gasLimit = gasLimit.multiply(BigInteger.valueOf(120)).divide(BigInteger.valueOf(100));

        // Get current gas price
        BigInteger gasPrice = web3j.ethGasPrice().send().getGasPrice();

        // Calculate total cost in wei
        BigInteger totalCostWei = gasLimit.multiply(gasPrice);

        return GasEstimate.builder()
            .gasLimit(gasLimit)
            .gasPrice(gasPrice)
            .totalCostWei(totalCostWei)
            .totalCostEth(Convert.fromWei(new BigDecimal(totalCostWei), Convert.Unit.ETHER))
            .build();
    }

    /**
     * EIP-1559 gas estimation (post-London fork).
     */
    public Eip1559GasEstimate estimateEip1559Gas() {
        EthBlock latestBlock = web3j.ethGetBlockByNumber(
            DefaultBlockParameterName.LATEST, false).send();

        BigInteger baseFee = latestBlock.getBlock().getBaseFeePerGas();

        // Priority fee (tip to miners) - typically 1-2 Gwei
        BigInteger maxPriorityFeePerGas = Convert.toWei("2", Convert.Unit.GWEI).toBigInteger();

        // Max fee = 2 * baseFee + priorityFee (covers base fee increases)
        BigInteger maxFeePerGas = baseFee.multiply(BigInteger.TWO).add(maxPriorityFeePerGas);

        return Eip1559GasEstimate.builder()
            .baseFee(baseFee)
            .maxPriorityFeePerGas(maxPriorityFeePerGas)
            .maxFeePerGas(maxFeePerGas)
            .build();
    }
}
```

### Nonce Management (Prevent Replay Attacks)

```java
@Service
@RequiredArgsConstructor
public class NonceManager {

    private final Web3j web3j;
    private final RedisTemplate<String, String> redisTemplate;

    private static final String NONCE_KEY_PREFIX = "wallet:nonce:";

    /**
     * Nonce = transaction counter for an address.
     * Each transaction must have unique, sequential nonce.
     *
     * Challenges:
     * - Concurrent transactions from same address
     * - Pending transactions that may fail
     * - Network reorgs
     */
    public synchronized BigInteger getNextNonce(String address) {
        String key = NONCE_KEY_PREFIX + address.toLowerCase();

        // Try to get from cache
        String cachedNonce = redisTemplate.opsForValue().get(key);

        if (cachedNonce != null) {
            BigInteger nonce = new BigInteger(cachedNonce);
            // Increment and store
            redisTemplate.opsForValue().set(key, nonce.add(BigInteger.ONE).toString());
            return nonce;
        }

        // Get from blockchain
        BigInteger networkNonce = getNetworkNonce(address);

        // Store next nonce
        redisTemplate.opsForValue().set(key, networkNonce.add(BigInteger.ONE).toString());

        return networkNonce;
    }

    private BigInteger getNetworkNonce(String address) {
        try {
            return web3j.ethGetTransactionCount(
                address,
                DefaultBlockParameterName.PENDING  // Include pending txs
            ).send().getTransactionCount();
        } catch (IOException e) {
            throw new BlockchainException("Failed to get nonce", e);
        }
    }

    /**
     * Reset nonce cache when transaction fails or is dropped.
     */
    public void resetNonce(String address) {
        String key = NONCE_KEY_PREFIX + address.toLowerCase();
        redisTemplate.delete(key);
    }
}
```

### Transaction Monitoring

```java
@Service
@RequiredArgsConstructor
public class TransactionMonitorService {

    private final Web3j web3j;
    private final TransactionRepository txRepository;

    private static final int REQUIRED_CONFIRMATIONS = 12;

    /**
     * Monitor transaction for confirmations.
     * Confirmations = current block - transaction block
     */
    @Scheduled(fixedDelay = 15000) // Every 15 seconds
    public void monitorPendingTransactions() {
        List<Transaction> pendingTxs = txRepository.findByStatus(TxStatus.PENDING);

        BigInteger currentBlock = getCurrentBlockNumber();

        for (Transaction tx : pendingTxs) {
            checkTransactionStatus(tx, currentBlock);
        }
    }

    private void checkTransactionStatus(Transaction tx, BigInteger currentBlock) {
        try {
            Optional<TransactionReceipt> receipt = web3j
                .ethGetTransactionReceipt(tx.getTxHash())
                .send()
                .getTransactionReceipt();

            if (receipt.isEmpty()) {
                // Still pending in mempool
                checkForStuckTransaction(tx);
                return;
            }

            TransactionReceipt txReceipt = receipt.get();

            // Check if transaction succeeded
            if (txReceipt.isStatusOK()) {
                BigInteger txBlock = txReceipt.getBlockNumber();
                int confirmations = currentBlock.subtract(txBlock).intValue();

                tx.setConfirmations(confirmations);
                tx.setBlockNumber(txBlock);
                tx.setGasUsed(txReceipt.getGasUsed());

                if (confirmations >= REQUIRED_CONFIRMATIONS) {
                    tx.setStatus(TxStatus.CONFIRMED);
                    tx.setConfirmedAt(LocalDateTime.now());
                    publishConfirmationEvent(tx);
                }
            } else {
                tx.setStatus(TxStatus.FAILED);
                tx.setFailureReason("Transaction reverted");
            }

            txRepository.save(tx);

        } catch (IOException e) {
            log.error("Failed to check transaction status: {}", tx.getTxHash(), e);
        }
    }

    private void checkForStuckTransaction(Transaction tx) {
        // Transaction pending for too long - may need to speed up or cancel
        if (tx.getCreatedAt().plusMinutes(30).isBefore(LocalDateTime.now())) {
            tx.setStatus(TxStatus.STUCK);
            txRepository.save(tx);
            alertOpsTeam(tx);
        }
    }
}
```

---

## 3. Token Standards

### ERC-20 (Fungible Tokens)

```java
@Service
@RequiredArgsConstructor
public class Erc20Service {

    private final Web3j web3j;

    /**
     * ERC-20 Standard Functions:
     * - totalSupply(): Total tokens in existence
     * - balanceOf(address): Token balance of address
     * - transfer(to, amount): Transfer tokens
     * - approve(spender, amount): Allow spender to withdraw
     * - transferFrom(from, to, amount): Transfer on behalf of
     * - allowance(owner, spender): Check approved amount
     */

    public BigInteger getTokenBalance(String tokenAddress, String walletAddress) {
        Function function = new Function(
            "balanceOf",
            List.of(new Address(walletAddress)),
            List.of(new TypeReference<Uint256>() {})
        );

        String encodedFunction = FunctionEncoder.encode(function);

        EthCall response = web3j.ethCall(
            org.web3j.protocol.core.methods.request.Transaction.createEthCallTransaction(
                walletAddress, tokenAddress, encodedFunction),
            DefaultBlockParameterName.LATEST
        ).send();

        List<Type> result = FunctionReturnDecoder.decode(
            response.getValue(), function.getOutputParameters());

        return ((Uint256) result.get(0)).getValue();
    }

    public String transferTokens(
            String tokenAddress,
            Wallet fromWallet,
            String toAddress,
            BigInteger amount) {

        Function function = new Function(
            "transfer",
            List.of(new Address(toAddress), new Uint256(amount)),
            List.of(new TypeReference<Bool>() {})
        );

        String encodedFunction = FunctionEncoder.encode(function);

        // Build transaction to token contract
        TransactionRequest request = TransactionRequest.builder()
            .fromWalletId(fromWallet.getId())
            .to(tokenAddress)
            .amount(BigDecimal.ZERO)  // No ETH transfer
            .data(encodedFunction)
            .build();

        return transactionService.sendTransaction(request).getTxHash();
    }
}
```

### ERC-721 (NFT)

```java
@Service
@RequiredArgsConstructor
public class Erc721Service {

    /**
     * ERC-721 Standard (NFT):
     * - Each token has unique tokenId
     * - ownerOf(tokenId): Get owner of NFT
     * - transferFrom(from, to, tokenId): Transfer NFT
     * - approve(to, tokenId): Approve single NFT transfer
     * - setApprovalForAll(operator, approved): Approve all NFTs
     */

    public String getNftOwner(String contractAddress, BigInteger tokenId) {
        Function function = new Function(
            "ownerOf",
            List.of(new Uint256(tokenId)),
            List.of(new TypeReference<Address>() {})
        );

        String result = callContract(contractAddress, function);
        return new Address(result).getValue();
    }

    public String getTokenUri(String contractAddress, BigInteger tokenId) {
        Function function = new Function(
            "tokenURI",
            List.of(new Uint256(tokenId)),
            List.of(new TypeReference<Utf8String>() {})
        );

        return callContract(contractAddress, function);
    }

    public String transferNft(
            String contractAddress,
            Wallet fromWallet,
            String toAddress,
            BigInteger tokenId) {

        Function function = new Function(
            "safeTransferFrom",
            List.of(
                new Address(fromWallet.getAddress()),
                new Address(toAddress),
                new Uint256(tokenId)
            ),
            List.of()
        );

        String encodedFunction = FunctionEncoder.encode(function);

        return transactionService.sendTransaction(
            TransactionRequest.builder()
                .fromWalletId(fromWallet.getId())
                .to(contractAddress)
                .data(encodedFunction)
                .build()
        ).getTxHash();
    }
}
```

### ERC-1155 (Multi-Token)

```java
/**
 * ERC-1155: Multi-Token Standard
 * - Batch transfers (multiple token types in one tx)
 * - Both fungible and non-fungible in same contract
 * - More gas efficient than separate ERC-20/721 contracts
 */
@Service
public class Erc1155Service {

    public Map<BigInteger, BigInteger> getBalanceBatch(
            String contractAddress,
            String walletAddress,
            List<BigInteger> tokenIds) {

        List<Address> addresses = tokenIds.stream()
            .map(id -> new Address(walletAddress))
            .collect(Collectors.toList());

        List<Uint256> ids = tokenIds.stream()
            .map(Uint256::new)
            .collect(Collectors.toList());

        Function function = new Function(
            "balanceOfBatch",
            List.of(
                new DynamicArray<>(Address.class, addresses),
                new DynamicArray<>(Uint256.class, ids)
            ),
            List.of(new TypeReference<DynamicArray<Uint256>>() {})
        );

        // ... call and decode
    }

    public String safeBatchTransfer(
            String contractAddress,
            Wallet fromWallet,
            String toAddress,
            List<BigInteger> tokenIds,
            List<BigInteger> amounts) {

        Function function = new Function(
            "safeBatchTransferFrom",
            List.of(
                new Address(fromWallet.getAddress()),
                new Address(toAddress),
                new DynamicArray<>(Uint256.class,
                    tokenIds.stream().map(Uint256::new).collect(Collectors.toList())),
                new DynamicArray<>(Uint256.class,
                    amounts.stream().map(Uint256::new).collect(Collectors.toList())),
                new DynamicBytes(new byte[0])  // data
            ),
            List.of()
        );

        // ... build and send transaction
    }
}
```

---

## 4. Exchange Patterns

### Order Book Matching Engine

```java
@Service
@RequiredArgsConstructor
public class OrderMatchingEngine {

    /**
     * Order book: Bid (buy) and Ask (sell) orders sorted by price.
     * Matching: Price-time priority (best price first, then earliest).
     */

    // Thread-safe order books
    private final ConcurrentSkipListMap<BigDecimal, LinkedList<Order>> buyOrders =
        new ConcurrentSkipListMap<>(Comparator.reverseOrder()); // Highest first
    private final ConcurrentSkipListMap<BigDecimal, LinkedList<Order>> sellOrders =
        new ConcurrentSkipListMap<>(); // Lowest first

    @Transactional
    public List<Trade> submitOrder(Order order) {
        List<Trade> trades = new ArrayList<>();

        if (order.getSide() == OrderSide.BUY) {
            trades = matchBuyOrder(order);
        } else {
            trades = matchSellOrder(order);
        }

        // If order not fully filled, add to book
        if (order.getRemainingQuantity().compareTo(BigDecimal.ZERO) > 0) {
            addToOrderBook(order);
        }

        return trades;
    }

    private List<Trade> matchBuyOrder(Order buyOrder) {
        List<Trade> trades = new ArrayList<>();

        while (buyOrder.getRemainingQuantity().compareTo(BigDecimal.ZERO) > 0) {
            Map.Entry<BigDecimal, LinkedList<Order>> bestAsk = sellOrders.firstEntry();

            if (bestAsk == null || bestAsk.getKey().compareTo(buyOrder.getPrice()) > 0) {
                // No matching sell orders
                break;
            }

            LinkedList<Order> sellQueue = bestAsk.getValue();
            Order sellOrder = sellQueue.peek();

            Trade trade = executeTrade(buyOrder, sellOrder, bestAsk.getKey());
            trades.add(trade);

            // Remove filled sell order
            if (sellOrder.getRemainingQuantity().compareTo(BigDecimal.ZERO) == 0) {
                sellQueue.poll();
                if (sellQueue.isEmpty()) {
                    sellOrders.remove(bestAsk.getKey());
                }
            }
        }

        return trades;
    }

    private Trade executeTrade(Order buyOrder, Order sellOrder, BigDecimal price) {
        BigDecimal quantity = buyOrder.getRemainingQuantity()
            .min(sellOrder.getRemainingQuantity());

        buyOrder.setFilledQuantity(buyOrder.getFilledQuantity().add(quantity));
        sellOrder.setFilledQuantity(sellOrder.getFilledQuantity().add(quantity));

        return Trade.builder()
            .buyOrderId(buyOrder.getId())
            .sellOrderId(sellOrder.getId())
            .price(price)
            .quantity(quantity)
            .executedAt(Instant.now())
            .build();
    }
}
```

### AMM Liquidity Pool (Constant Product)

```java
/**
 * Automated Market Maker (AMM) - Constant Product Formula
 * x * y = k
 *
 * Where:
 * x = Reserve of token A
 * y = Reserve of token B
 * k = Constant (invariant)
 */
@Service
public class AmmService {

    /**
     * Calculate output amount for a swap.
     * Formula: dy = (y * dx) / (x + dx)
     * With 0.3% fee: dy = (y * dx * 997) / (x * 1000 + dx * 997)
     */
    public BigDecimal calculateSwapOutput(
            BigDecimal reserveIn,
            BigDecimal reserveOut,
            BigDecimal amountIn) {

        BigDecimal amountInWithFee = amountIn.multiply(new BigDecimal("997"));
        BigDecimal numerator = amountInWithFee.multiply(reserveOut);
        BigDecimal denominator = reserveIn
            .multiply(new BigDecimal("1000"))
            .add(amountInWithFee);

        return numerator.divide(denominator, 18, RoundingMode.DOWN);
    }

    /**
     * Calculate price impact for a trade.
     * High impact = poor execution price.
     */
    public BigDecimal calculatePriceImpact(
            BigDecimal reserveIn,
            BigDecimal reserveOut,
            BigDecimal amountIn) {

        // Spot price before trade
        BigDecimal spotPrice = reserveOut.divide(reserveIn, 18, RoundingMode.HALF_UP);

        // Effective price after trade
        BigDecimal amountOut = calculateSwapOutput(reserveIn, reserveOut, amountIn);
        BigDecimal effectivePrice = amountOut.divide(amountIn, 18, RoundingMode.HALF_UP);

        // Impact = (spotPrice - effectivePrice) / spotPrice
        return spotPrice.subtract(effectivePrice)
            .divide(spotPrice, 6, RoundingMode.HALF_UP)
            .multiply(new BigDecimal("100"));
    }

    /**
     * Slippage protection: Fail if output less than minimum.
     */
    public void validateSlippage(
            BigDecimal expectedOutput,
            BigDecimal actualOutput,
            BigDecimal maxSlippagePercent) {

        BigDecimal minOutput = expectedOutput.multiply(
            BigDecimal.ONE.subtract(maxSlippagePercent.divide(new BigDecimal("100"))));

        if (actualOutput.compareTo(minOutput) < 0) {
            throw new SlippageExceededException(
                "Output " + actualOutput + " less than minimum " + minOutput);
        }
    }
}
```

### Price Oracle Integration

```java
@Service
@RequiredArgsConstructor
public class PriceOracleService {

    private final Web3j web3j;

    // Chainlink Price Feed addresses
    private static final String ETH_USD_FEED = "0x5f4eC3Df9cbd43714FE2740f5E3616155c5b8419";

    /**
     * Chainlink oracle: decentralized price feeds.
     * Returns price with 8 decimal places.
     */
    public BigDecimal getEthUsdPrice() {
        Function function = new Function(
            "latestRoundData",
            List.of(),
            List.of(
                new TypeReference<Uint80>() {},   // roundId
                new TypeReference<Int256>() {},   // answer (price)
                new TypeReference<Uint256>() {},  // startedAt
                new TypeReference<Uint256>() {},  // updatedAt
                new TypeReference<Uint80>() {}    // answeredInRound
            )
        );

        String encoded = FunctionEncoder.encode(function);

        EthCall response = web3j.ethCall(
            org.web3j.protocol.core.methods.request.Transaction.createEthCallTransaction(
                null, ETH_USD_FEED, encoded),
            DefaultBlockParameterName.LATEST
        ).send();

        List<Type> decoded = FunctionReturnDecoder.decode(
            response.getValue(), function.getOutputParameters());

        BigInteger rawPrice = ((Int256) decoded.get(1)).getValue();

        // Chainlink uses 8 decimals for USD pairs
        return new BigDecimal(rawPrice).divide(
            new BigDecimal("100000000"), 8, RoundingMode.HALF_UP);
    }

    /**
     * TWAP (Time-Weighted Average Price) for manipulation resistance.
     */
    public BigDecimal getTwapPrice(String poolAddress, int windowSeconds) {
        // Query historical prices and calculate weighted average
        // Used by Uniswap v3 and other protocols
    }
}
```

---

## 5. DeFi Primitives

### Lending/Borrowing (Aave Model)

```java
/**
 * DeFi Lending Model:
 * 1. Suppliers deposit assets, earn interest
 * 2. Borrowers provide collateral, borrow assets
 * 3. Interest rates algorithmically determined by utilization
 * 4. Under-collateralized positions liquidated
 */
@Service
public class LendingProtocolService {

    /**
     * Utilization Rate = Borrowed / (Supplied + Borrowed)
     * Higher utilization = higher interest rates
     */
    public BigDecimal calculateUtilizationRate(
            BigDecimal totalSupplied,
            BigDecimal totalBorrowed) {

        BigDecimal totalLiquidity = totalSupplied.add(totalBorrowed);
        if (totalLiquidity.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        return totalBorrowed.divide(totalLiquidity, 18, RoundingMode.HALF_UP);
    }

    /**
     * Interest rate model (jump rate model).
     * - Below optimal utilization: gentle slope
     * - Above optimal utilization: steep slope (discourages over-borrowing)
     */
    public BigDecimal calculateBorrowRate(BigDecimal utilization) {
        BigDecimal optimalUtilization = new BigDecimal("0.80"); // 80%
        BigDecimal baseRate = new BigDecimal("0.02");           // 2%
        BigDecimal slope1 = new BigDecimal("0.04");             // 4%
        BigDecimal slope2 = new BigDecimal("0.75");             // 75% (jump rate)

        if (utilization.compareTo(optimalUtilization) <= 0) {
            // Normal rate: baseRate + (utilization * slope1)
            return baseRate.add(utilization.multiply(slope1));
        } else {
            // Jump rate: normalRate + ((utilization - optimal) * slope2)
            BigDecimal normalRate = baseRate.add(optimalUtilization.multiply(slope1));
            BigDecimal excessUtilization = utilization.subtract(optimalUtilization);
            return normalRate.add(excessUtilization.multiply(slope2));
        }
    }

    /**
     * Health Factor = (Collateral Value * Liquidation Threshold) / Borrowed Value
     * Health Factor < 1 = position can be liquidated
     */
    public BigDecimal calculateHealthFactor(
            BigDecimal collateralValueUsd,
            BigDecimal borrowedValueUsd,
            BigDecimal liquidationThreshold) {

        if (borrowedValueUsd.compareTo(BigDecimal.ZERO) == 0) {
            return new BigDecimal("999"); // Max health (no borrows)
        }

        return collateralValueUsd
            .multiply(liquidationThreshold)
            .divide(borrowedValueUsd, 4, RoundingMode.DOWN);
    }
}
```

### Liquidation Engine

```java
@Service
@RequiredArgsConstructor
public class LiquidationService {

    /**
     * Liquidation process:
     * 1. Monitor all positions for health factor < 1
     * 2. Allow liquidators to repay debt and seize collateral
     * 3. Liquidator receives bonus (incentive)
     */

    @Scheduled(fixedDelay = 5000) // Check every 5 seconds
    public void monitorPositions() {
        List<BorrowPosition> positions = positionRepository.findActivePositions();

        for (BorrowPosition position : positions) {
            BigDecimal healthFactor = calculateHealthFactor(position);

            if (healthFactor.compareTo(BigDecimal.ONE) < 0) {
                markForLiquidation(position);
            }
        }
    }

    /**
     * Execute liquidation:
     * - Liquidator repays up to 50% of debt
     * - Receives collateral + liquidation bonus (typically 5-10%)
     */
    @Transactional
    public LiquidationResult liquidate(
            Long positionId,
            BigDecimal repayAmount,
            String liquidatorAddress) {

        BorrowPosition position = positionRepository.findById(positionId)
            .orElseThrow(() -> new PositionNotFoundException(positionId));

        // Verify position is liquidatable
        BigDecimal healthFactor = calculateHealthFactor(position);
        if (healthFactor.compareTo(BigDecimal.ONE) >= 0) {
            throw new NotLiquidatableException("Health factor >= 1");
        }

        // Max 50% of debt can be repaid in one liquidation
        BigDecimal maxRepay = position.getBorrowedAmount()
            .multiply(new BigDecimal("0.5"));
        repayAmount = repayAmount.min(maxRepay);

        // Calculate collateral to seize (with 5% bonus)
        BigDecimal collateralPrice = priceOracle.getPrice(position.getCollateralAsset());
        BigDecimal debtPrice = priceOracle.getPrice(position.getBorrowedAsset());
        BigDecimal liquidationBonus = new BigDecimal("1.05");

        BigDecimal collateralToSeize = repayAmount
            .multiply(debtPrice)
            .divide(collateralPrice, 18, RoundingMode.DOWN)
            .multiply(liquidationBonus);

        // Execute transfers
        transferDebtRepayment(liquidatorAddress, position, repayAmount);
        transferCollateralToLiquidator(liquidatorAddress, position, collateralToSeize);

        return LiquidationResult.builder()
            .positionId(positionId)
            .repaidAmount(repayAmount)
            .seizedCollateral(collateralToSeize)
            .liquidatorBonus(collateralToSeize.multiply(new BigDecimal("0.05")))
            .build();
    }
}
```

---

## 6. Security

### Reentrancy Prevention

```java
/**
 * Reentrancy Attack: Malicious contract calls back into vulnerable contract
 * before state is updated, allowing multiple withdrawals.
 *
 * Prevention: Checks-Effects-Interactions pattern
 */
@Service
public class SecureWithdrawalService {

    private final Map<String, Boolean> withdrawalLocks = new ConcurrentHashMap<>();

    /**
     * Secure withdrawal with reentrancy guard.
     */
    @Transactional
    public void withdraw(String userAddress, BigDecimal amount) {
        // 1. CHECKS - Validate before any state changes
        if (withdrawalLocks.getOrDefault(userAddress, false)) {
            throw new ReentrancyException("Withdrawal already in progress");
        }

        BigDecimal balance = getBalance(userAddress);
        if (balance.compareTo(amount) < 0) {
            throw new InsufficientBalanceException();
        }

        // 2. EFFECTS - Update state BEFORE external call
        withdrawalLocks.put(userAddress, true);
        try {
            updateBalance(userAddress, balance.subtract(amount));

            // 3. INTERACTIONS - External calls LAST
            transferFunds(userAddress, amount);

        } finally {
            withdrawalLocks.remove(userAddress);
        }
    }
}
```

### Flash Loan Attack Awareness

```java
/**
 * Flash Loan: Borrow large amounts without collateral, must repay in same tx.
 * Attack vector: Manipulate prices/states within single transaction.
 *
 * Mitigation:
 * - Use TWAP (time-weighted prices) instead of spot prices
 * - Add time delays for sensitive operations
 * - Validate oracle freshness
 */
@Service
public class FlashLoanProtection {

    /**
     * Check if price oracle data is fresh enough.
     */
    public void validateOracleFreshness(OracleData data, int maxAgeSeconds) {
        long dataAge = Instant.now().getEpochSecond() - data.getTimestamp();

        if (dataAge > maxAgeSeconds) {
            throw new StaleOracleDataException(
                "Oracle data is " + dataAge + " seconds old, max allowed: " + maxAgeSeconds);
        }
    }

    /**
     * Use TWAP instead of spot price for large transactions.
     */
    public BigDecimal getSafePrice(String asset, BigDecimal transactionSize) {
        BigDecimal threshold = new BigDecimal("100000"); // $100k

        if (transactionSize.compareTo(threshold) > 0) {
            // Use 30-minute TWAP for large transactions
            return priceOracle.getTwapPrice(asset, 1800);
        }

        return priceOracle.getSpotPrice(asset);
    }
}
```

### Key Management (HSM)

```java
/**
 * Hardware Security Module (HSM) integration for key management.
 * Private keys NEVER leave the HSM.
 */
@Service
@RequiredArgsConstructor
public class HsmKeyVaultService implements KeyVaultService {

    private final AwsKmsClient kmsClient;

    /**
     * Keys are generated and stored in HSM.
     * Only key references are returned to application.
     */
    @Override
    public KeyDerivationResult deriveKey(String masterKeyRef, String derivationPath) {
        // Call HSM to derive key - private key never leaves HSM
        DeriveKeyResponse response = kmsClient.deriveKey(
            DeriveKeyRequest.builder()
                .masterKeyId(masterKeyRef)
                .derivationPath(derivationPath)
                .build()
        );

        return KeyDerivationResult.builder()
            .keyReference(response.getDerivedKeyId())
            .publicKey(response.getPublicKey())
            .build();
    }

    /**
     * Transaction signing happens inside HSM.
     */
    @Override
    public byte[] signTransaction(String keyReference, RawTransaction tx, String chainId) {
        byte[] txHash = TransactionEncoder.encode(tx, Long.parseLong(chainId));

        SignResponse response = kmsClient.sign(
            SignRequest.builder()
                .keyId(keyReference)
                .message(txHash)
                .signingAlgorithm(SigningAlgorithm.ECDSA_SHA_256)
                .build()
        );

        return response.getSignature();
    }
}
```

### Rate Limiting Withdrawals

```java
@Service
@RequiredArgsConstructor
public class WithdrawalRateLimiter {

    private final RedisTemplate<String, String> redis;

    /**
     * Rate limit withdrawals to prevent rapid fund drainage.
     */
    public void checkWithdrawalLimit(String userId, BigDecimal amount) {
        String dailyKey = "withdrawal:daily:" + userId;
        String hourlyKey = "withdrawal:hourly:" + userId;

        BigDecimal dailyWithdrawn = getWithdrawnAmount(dailyKey);
        BigDecimal hourlyWithdrawn = getWithdrawnAmount(hourlyKey);

        BigDecimal dailyLimit = new BigDecimal("100000");  // $100k daily
        BigDecimal hourlyLimit = new BigDecimal("25000");  // $25k hourly

        if (dailyWithdrawn.add(amount).compareTo(dailyLimit) > 0) {
            throw new WithdrawalLimitExceededException("Daily limit exceeded");
        }

        if (hourlyWithdrawn.add(amount).compareTo(hourlyLimit) > 0) {
            throw new WithdrawalLimitExceededException("Hourly limit exceeded");
        }
    }

    @Transactional
    public void recordWithdrawal(String userId, BigDecimal amount) {
        String dailyKey = "withdrawal:daily:" + userId;
        String hourlyKey = "withdrawal:hourly:" + userId;

        incrementAmount(dailyKey, amount, Duration.ofDays(1));
        incrementAmount(hourlyKey, amount, Duration.ofHours(1));
    }
}
```

---

## Best Practices

### Blockchain Integration

1. **Use HSM** for all private key operations - keys never in memory
2. **Nonce management** is critical - use sequential nonces with locking
3. **Gas estimation** with buffer - add 20% to estimated gas
4. **Confirmation monitoring** - wait for sufficient confirmations (12+ for ETH)

### DeFi Safety

1. **Price oracles** - use TWAP, not spot prices for large transactions
2. **Slippage protection** - always set minimum output amounts
3. **Health factor monitoring** - real-time position monitoring
4. **Rate limiting** - limit withdrawal frequency and amounts

### Security

1. **Checks-Effects-Interactions** pattern prevents reentrancy
2. **Flash loan awareness** - validate oracle freshness
3. **Multi-sig** for large/critical operations
4. **Audit trail** - log all transactions with full context

---

## Checklist

Before deploying crypto/DeFi features:

- [ ] Private keys stored in HSM, never in application memory
- [ ] Nonce management handles concurrent transactions
- [ ] Gas estimation includes safety buffer
- [ ] Transaction monitoring for confirmations
- [ ] Price oracles validated for freshness
- [ ] Slippage protection on all swaps
- [ ] Reentrancy guards on withdrawal functions
- [ ] Rate limiting on withdrawals
- [ ] Multi-sig for high-value operations
- [ ] Comprehensive audit logging
