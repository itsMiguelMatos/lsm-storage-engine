# LSM storage engine

This small storage kernel separates incoming writes from immutable sorted disk segments. It is useful for understanding why storage engines batch writes instead of rewriting a sorted file for every update.

```text
put -> sorted MemTable -> flush -> immutable SSTable
get -> MemTable -> newest segment -> older segments
compact -> merge oldest to newest -> new segment
```

The MemTable is a TreeMap. Flushing writes a temporary file, forces its contents and atomically renames it. The newest value wins during lookup and compaction. Compaction publishes the merged segment before removing older files.

## Example

```java
try (var store = new engine.LsmStore(java.nio.file.Path.of("data"), 2)) {
    store.put("alpha", "1");
    store.put("beta", "2");
    store.put("alpha", "3");
    store.flush();
    store.compact();
    System.out.println(store.get("alpha").orElseThrow()); // 3
}
```

Each segment starts with an entry count, followed by sorted key/value pairs encoded using Java modified UTF. The directory lock prevents concurrent cooperating writers.

## What this implementation does not promise

Unflushed writes can be lost after a crash. There is no WAL integration, Bloom filter, sparse index, deletion marker or checksum yet. Reads decode entire segments, so this is an educational kernel rather than a high-performance database. Compaction requires memory proportional to the distinct keys. Atomic rename requires filesystem support; directory metadata is not explicitly synchronized. The implementation is not a power-loss durability guarantee.

Build: `mvn package` with Java 17.
