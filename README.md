# Ad-Targeting Engine

A practice project implementing a multi-dimensional ad targeting engine with Redis inverted index, truth-table-driven predicate logic, and real-time eCPM bidding. Core logic is grounded in discrete mathematics and software engineering principles.

---

## Background

This project demonstrates the engineering pipeline of a commercial ad-serving platform: **Index Construction → Predicate Evaluation → Real-Time Bidding**. It supports multi-dimensional targeting (geo-location, user profile, keywords) with high-concurrency retrieval and RTA (Real-Time Auction).

---

## Tech Stack

| Component | Technology | Version |
|-----------|-----------|---------|
| Language | Java | 17 |
| Framework | Spring Boot | 3.2.5 |
| Cache & Index | Redis (Lettuce + Redisson) | — |
| Message Queue | Apache Kafka | — |
| Build Tool | Maven | — |

---

## Project Structure

```
ad-targeting-engine/
├── pom.xml
├── src/main/resources/
│   └── application.yml
└── src/main/java/com/ad/targeting/
    ├── AdTargetingApplication.java          # Entry point
    ├── model/                               # Data models
    │   ├── Ad.java                          # Ad entity (CPM/CPC/CPA)
    │   ├── TargetingCondition.java          # Targeting condition (8-dim bitmask + predicate)
    │   ├── UserProfile.java                 # User profile (multi-level location)
    │   ├── TargetingRequest.java            # Targeting request
    │   ├── TargetingResponse.java           # Targeting response
    │   └── UserBehaviorEvent.java           # Kafka behavior event
    ├── predicate/                           # Truth-table-driven targeting
    │   ├── TruthTableEvaluator.java         # Bit-vector encoding + logic ops + report
    │   ├── DimensionPredicateStrategy.java  # Strategy interface
    │   ├── LocationPredicateStrategy.java
    │   ├── AgePredicateStrategy.java
    │   ├── GenderPredicateStrategy.java
    │   ├── DevicePredicateStrategy.java
    │   └── KeywordPredicateStrategy.java
    ├── index/
    │   └── AdIndexManager.java              # Redis inverted index (Set / ZSet)
    ├── bidding/
    │   └── EcpmCalculator.java              # eCPM normalization + weighted sort + CTR update
    ├── service/
    │   └── AdTargetingService.java          # Core targeting service
    ├── kafka/
    │   ├── BehaviorEventProducer.java       # Kafka Producer
    │   └── BehaviorEventConsumer.java       # Kafka Consumer (CTR -> eCPM loop)
    ├── controller/
    │   └── AdTargetingController.java       # REST API
    └── runner/
        └── DemoRunner.java                  # Auto-run 5-stage demo on startup
```

---

## Core Modules

### 1. Truth-Table-Driven Targeting Architecture

Multi-dimensional conditions are abstracted into a **Predicate Logic** model, eliminating nested if-else and reducing cyclomatic complexity from O(n) to O(1) via bitmask lookup.

```
Each targeting dimension D_i corresponds to a proposition P_i ∈ {true, false}

Bit-vector encoding:  result = Σ (P_i ? 2^i : 0)  for i in {0, 1, ..., n-1}

Logical operations (Boolean algebra):
  AND (Conjunction / ∧):  result_a & result_b
  OR  (Disjunction / ∨):  result_a | result_b
  NOT (Negation / ¬):     ~result_a & mask
```

8 dimensions, each occupying one bit (0-7):

| Bit | Dimension | Description |
|-----|-----------|-------------|
| 0 | LOCATION | Geographic location |
| 1 | AGE | Age range |
| 2 | GENDER | Gender |
| 3 | DEVICE | Device type |
| 4 | OS | Operating system |
| 5 | KEYWORD | Keyword matching |
| 6 | TIME_SLOT | Time slot |
| 7 | USER_INTEREST | User interest |

### 2. Redis Inverted Index

Leverages Redis Set to build inverted indexes for ad materials, enabling millisecond-level candidate filtering.

```
Location index:  ad:idx:location:city:beijing  -> {ad:001, ad:003}
Content index:   ad:idx:word:tech              -> {ad:001, ad:003}
Base eCPM:       ad:ecpm:base                  -> ZSet (score=eCPM, member=adId)
```

| Operation | Redis Command | Purpose |
|-----------|--------------|---------|
| Union | `SUNIONSTORE` | Multi-location merge, synonym recall |
| Intersection | `SINTERSTORE` | Multi-keyword cross matching |
| Difference | `SDIFFSTORE` | Exclude ads with specific keywords |
| Weighted Intersection | `ZINTERSTORE ... WEIGHTS` | eCPM weighted ranking |

### 3. Unified eCPM Bidding Model

Normalizes three billing models into eCPM (estimated Cost Per Mille) for fair auction:

```
CPM ads:  eCPM = baseCPM
CPC ads:  eCPM = price × CTR × 1000
CPA ads:  eCPM = price × CTR × actionRate × 1000
```

Weighted scoring via Redis ZINTERSTORE:

```
finalEcpm = α × baseEcpm + β × additionValue
         = 1.0 × baseEcpm + 0.5 × additionValue
```

Multi-keyword addition value approximation (`(max + min) / 2`):

```
The weighted average lies in [min(aᵢ), max(aᵢ)].
(max + min) / 2 falls in the same interval, serving as a reasonable approximation.
```

### 4. Performance Optimization

Adopts a "small intersection first, large union second" strategy to minimize Redis memory footprint and response latency.

```
Strategy A (Union first — slow):    Strategy B (Intersection first — this impl — fast):

┌─────────────┐                     ┌─────────────┐
│ SUNIONSTORE  │                     │ SUNIONSTORE  │ <- locations (small set)
│ all values   │                     │ location     │
│    ↓         │                     │ candidates   │
│ SINTERSTORE  │ <- large-scale      │    ↓         │
│ w/ location  │                     │ SINTERSTORE  │ <- per-word (small scale)
└─────────────┘                     │    ↓         │
                                    │ ZUNIONSTORE  │ <- merge final results
                                    └─────────────┘
```

### 5. Kafka Behavior Learning Loop

Implements the closed-loop pipeline: **Data Collection → Stream Processing → Online Retrieval**.

```
User behavior (impression / click / action)
       │
       ▼  Kafka: ad-behavior-events
┌─────────────┐
│  Consumer   │
│  consume    │
│  calc CTR   │  <- EMA: CTR_new = α × CTR_instant + (1-α) × CTR_old
│  update     │
│  eCPM       │
│    ↓        │
│  Redis ZSet │  <- feed back to eCPM weight scores in real time
└─────────────┘
```

---

## Quick Start

### Prerequisites

- JDK 17+
- Maven 3.8+
- Redis (`localhost:6379`)
- Kafka (`localhost:9092`, optional)

### Run

```bash
# Start Redis (start Kafka separately if needed)
docker run -d -p 6379:6379 redis:7

# Build and run
cd ad-targeting-engine
mvn clean compile
mvn spring-boot:run
```

On startup, a 5-stage demo runs automatically with console output:

```
Stage 1: Ad registration & index construction
Stage 2: Truth-table-driven predicate evaluation
Stage 3: Full targeting pipeline
Stage 4: eCPM bidding & ranking
Stage 5: Discrete math & bitwise operation verification
```

### Visual Dashboard

After startup, open `http://localhost:8080/` to use the built-in AdScope dashboard. It provides:

- user-profile presets and an interactive targeting request form;
- a structured candidate funnel with per-stage latency;
- eCPM ranking with base score and keyword addition breakdown;
- truth-table and bitmask explanations for accepted and rejected candidates;
- click/action simulation with live exposure, CTR, and conversion metrics.

Kafka is optional and disabled by default so the targeting engine can run with Redis alone. Set
`KAFKA_ENABLED=true` before startup to enable the asynchronous behavior-learning loop.

The demo loads 5,000 deterministic ads by default. Override the dataset size when starting the
application (supported range: 4–100,000):

```powershell
$env:DEMO_AD_COUNT="20000"
mvn spring-boot:run
```

Large datasets are written through bounded Redis pipelines. Targeting uses batched runtime-stat
reads and a Top-N heap, while truth-table details are capped at 100 records per response to keep
the dashboard payload stable even when thousands of candidates are evaluated.

### REST API

```bash
# Ad targeting request
curl -X POST http://localhost:8080/api/v1/ad/target \
  -H "Content-Type: application/json" \
  -d '{
    "userProfile": {
      "userId": "user001",
      "location": {"city": "Beijing", "province": "Beijing", "country": "China"},
      "age": 25,
      "gender": "M",
      "device": "MOBILE",
      "os": "Android",
      "pageKeywords": ["tech", "phone", "digital"]
    },
    "maxAds": 3
  }'

# Record ad click
curl -X POST "http://localhost:8080/api/v1/ad/click/{targetingId}"

# Trigger manual eCPM update
curl -X POST http://localhost:8080/api/v1/ad/ecpm/update/ad:001
```

---

## Discrete Math Verification

All core logic has formal discrete mathematics descriptions, verified by unit tests:

| Verification | Mathematical Basis | Test Coverage |
|-------------|-------------------|---------------|
| Bitmask uniqueness | `mask(D_i) = 2^i`, distinct i → distinct masks | ✓ |
| AND/OR/NOT bitwise ops | Boolean algebra laws | ✓ |
| Predicate evaluation | Propositional logic truth table | ✓ |
| eCPM formula | Linear weighted combination | ✓ |
| CTR update | Exponential Moving Average (EMA) | ✓ |
| Set operations | Set theory (∪ ∩ \) laws | ✓ |

Run tests:

```bash
mvn test
```

---

## References

- *Redis in Action* §7.1–§7.3 — Inverted index, ordered index, ad targeting
- Computational Advertising — eCPM normalization and auction theory
- Discrete Mathematics — Propositional logic, Boolean algebra, set theory
