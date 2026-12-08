# 🔍 SQL Query Cost Estimator

A query optimizer in miniature. It takes an SQL query and a JSON file with database statistics, checks that the query is valid, considers different ways of evaluating it, and returns the cheapest plan together with its estimated cost in **block transfers**.

Project for the course **Databases** at the School of Electrical Engineering, University of Belgrade. Written in **Java 17** with no external libraries (JUnit is used only for tests).

## Example

Output shortened:

```
$ java -jar cost-estimator.jar --stats examples/university.json --query \
  "SELECT s.name, e.grade FROM student s JOIN enrollment e ON s.id = e.student_id WHERE e.grade = 10"

✔ Query is valid.

Best plan  (M = 12 buffer blocks)

Project
│   columns: s.name, e.grade
└── Merge join   [≈ 10,000 rec, 1,667 blk]
    │   condition: s.id = e.student_id
    │   cost: cost(outer) + cost(inner) + sort(outer) + sort(inner) = 1000 + 2500 + 0 + 2000 = 5500;
    │         sort(outer): already sorted on s.id; sort(inner): 2 · 500 · ⌈log_11(42)⌉ = 2000
    ├── outer: Linear scan on student s   [≈ 10,000 rec, 1,000 blk]
    │       cost: b = 1000
    └── inner: Linear scan on enrollment e   [≈ 10,000 rec, 500 blk]
            condition: e.grade = 10
            cost: b = 2500

ESTIMATED COST:   5,500 block transfers
```

The optimizer noticed that `student` is already stored sorted on `id`, so a merge join only has to sort the filtered `enrollment` records. With `--verbose` it also prints every alternative it rejected:

```
alternatives considered:
    Block nested-loop join (inner selection materialised)        54,000
    Indexed nested-loop join (secondary B+ tree index on student_id) 81,000
  ✔ Merge join on s.id = e.student_id                            5,500
    Hash join                                                    9,500
```

## How it works

```
SQL ──▶ Lexer ──▶ Parser ──▶ Semantic analysis ──▶ Optimizer ──▶ Best plan + cost
                    │               │                   ▲
                  syntax         names, types           │
                  errors         errors          statistics (JSON)
```

| Stage | Package | What it does |
|---|---|---|
| Lexer | `sql` | Splits the query into tokens (keywords, names, numbers, strings, operators) |
| Parser | `sql` | Recursive-descent parser that builds a syntax tree and reports errors with line and column |
| Semantic analysis | `semantic` | Resolves tables, aliases and columns; detects unknown and ambiguous names and type mismatches; sorts conditions into selections and join conditions |
| Statistics | `catalog`, `json` | Reads and validates the JSON statistics (a custom JSON parser, no libraries) |
| Size estimation | `cost` | Estimates how many records and blocks each step produces |
| Optimizer | `plan` | Chooses the access path for each table, the join algorithm for each join and the join order |

## Algorithms and cost formulas

Notation: **b** = blocks, **n** = records, **f** = records per block, **M** = buffer blocks, **h** = B+ tree height, **sc** = matching records.

### Selection

| Algorithm | Cost |
|---|---|
| Linear scan | b (b/2 for equality on a key) |
| Binary search (file sorted on the attribute) | ⌈log₂ b⌉ + ⌈sc/f⌉ − 1 |
| Primary B+ tree index | h + ⌈sc/f⌉ (h + 1 on a key) |
| Secondary B+ tree index | h + sc |
| Hash index (equality only) | 1 + sc, or 1 + ⌈sc/f⌉ when clustering |

When there are several conditions, the cheapest one drives the access and the others are checked on each record as it is read.

### Join

| Algorithm | Cost |
|---|---|
| Nested-loop | cost(r) + n_r · b_s |
| Block nested-loop | cost(r) + ⌈b_r / (M − 2)⌉ · b_s |
| Indexed nested-loop | cost(r) + n_r · c, where c is the cost of one index lookup |
| Merge join | cost(r) + cost(s) + sort(r) + sort(s), skipping inputs that are already sorted |
| Hash join | cost(r) + cost(s) + 2 · (b_r + b_s) · ⌈log_{M−1}(b_build) − 1⌉ |

If one input fits in memory, it is read only once. For nested loops on a filtered table, the optimizer compares scanning the whole table on every pass with writing the filtered result once and scanning that.

### External merge sort

Used for merge join inputs and for `ORDER BY`: 2 · b · ⌈log_{M−1}(b / M)⌉ extra transfers, or nothing if the data fits in memory or is already sorted.

### Size estimation

| Condition | Fraction of records kept |
|---|---|
| A = v | 1 / V(A) |
| A ≠ v | 1 − 1 / V(A) |
| A < v, A ≤ v | (v − min) / (max − min) |
| A > v, A ≥ v | (max − v) / (max − min) |
| r ⋈ s on A = B | n_r · n_s / max(V(A, r), V(B, s)) records |

### Join order

All left-deep join orders are tried for up to 8 tables. Orders that would require a Cartesian product are skipped when another order avoids one. Larger queries use a greedy strategy.

## Supported SQL

```sql
SELECT * | col, ... | t.*
FROM table [alias] { , table [alias] | [INNER] JOIN table [alias] ON condition }
[WHERE condition]
[ORDER BY col [ASC | DESC]]
```

Conditions are comparisons (`=`, `<>`, `!=`, `<`, `<=`, `>`, `>=`) between columns and constants, combined with `AND`. Unsupported features such as `OR` and `GROUP BY` produce a clear error message.

## Statistics file

```json
{
  "bufferBlocks": 12,
  "tables": [
    {
      "name": "student",
      "records": 10000,
      "blocks": 1000,
      "sortedOn": "id",
      "columns": [
        { "name": "id",   "type": "int",    "distinct": 10000, "min": 1, "max": 10000 },
        { "name": "name", "type": "string", "distinct": 9500 }
      ],
      "indexes": [
        { "column": "id", "type": "btree", "clustering": true, "height": 3 }
      ]
    }
  ]
}
```

The file is validated as well. For example, a column cannot have more distinct values than the table has records, and an index must refer to an existing column. See [`examples/university.json`](examples/university.json) for a complete example with four tables.

## Getting started

Requires **Java 17+**.

```bash
git clone https://github.com/YOUR-USERNAME/sql-query-cost-estimator.git
cd sql-query-cost-estimator
./build.sh                     # or: mvn package
```

Run one query:

```bash
java -jar cost-estimator.jar --stats examples/university.json \
     --query "SELECT * FROM student WHERE id = 1234"
```

Run a file with several queries and show every alternative:

```bash
java -jar cost-estimator.jar --stats examples/university.json \
     --query-file examples/queries.sql --verbose
```

[`examples/queries.sql`](examples/queries.sql) has ten queries: selections, two-, three- and four-table joins, and examples of syntax and semantic errors.

Run the tests (31 tests: cost formulas, validation, plan selection):

```bash
mvn test
```

## Project structure

```
src/main/java/costestimator/
├── Main.java                  # command-line interface
├── json/                      # JSON parser
├── catalog/                   # statistics: tables, columns, indexes
├── sql/                       # lexer, parser, syntax tree
├── semantic/                  # name resolution and validation
├── cost/                      # cost formulas, selectivity, size estimates
└── plan/                      # access paths, join algorithms, join order, output
src/test/java/costestimator/   # JUnit tests
examples/                      # statistics and example queries
```

## Assumptions

- Cost is measured in block transfers only; disk seeks are not counted.
- The cost of writing the final result is not included, since it is the same for every plan.
- Intermediate results are pipelined to the next operator, except where an algorithm needs to write them (sorting, hash partitioning, a materialised inner input).
- Conditions are independent, so their selectivities multiply.
- Formulas follow Silberschatz, Korth, Sudarshan: *Database System Concepts*.

## Author

**Anđela Nastasijević:** [GitHub](https://github.com/YOUR-USERNAME)
