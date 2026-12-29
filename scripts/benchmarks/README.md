# Offline SQLite projection benchmark

These are synthetic records, not user files. From the repository root, use Kotlin 2.0+ compiler/JDK17 and Python 3:

```sh
tmp="$(mktemp -d)"
kotlinc app/src/main/java/com/umv/app/{MediaRules,MediaAvailability,LibraryQuery}.kt scripts/benchmarks/FixturePlans.kt -d "$tmp/plans.jar"
kotlin -classpath "$tmp/plans.jar" com.umv.app.FixturePlansKt | python3 scripts/benchmarks/compare_ids.py
```

The executable prints the 102 query plans from the current Android Kotlin source; Python runs each old/full and new/compact query on the same 10,000-row fixture and compares the exact order of eligible IDs. Cell counts describe database data selected, not frame time, battery use, or a measured speedup on a phone.
