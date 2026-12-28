package com.example.taczmeshloader.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Per-model, load-time DFS index. Bone names/topology are fixed; poses stay live. */
final class BoneNameIndex<T> {
    private final Map<String, T> firstByName = new HashMap<>();

    BoneNameIndex(T root, Function<T, String> name,
                  Function<T, ? extends Iterable<? extends T>> children) {
        collect(root, name, children);
    }

    private void collect(T bone, Function<T, String> name,
                         Function<T, ? extends Iterable<? extends T>> children) {
        String key = name.apply(bone);
        // A null bone name never matches the old non-null String.equals query.
        if (key != null) firstByName.putIfAbsent(key, bone);
        for (T child : children.apply(bone)) collect(child, name, children);
    }

    T find(String name) {
        // Preserve the old name.equals(...) failure for a null query.
        return firstByName.get(Objects.requireNonNull(name));
    }
}
