package io.github.netakiryosuke.harness.rules;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 一つのモジュールで利用する設定。選択された規約が必要とする値だけを変換する。 */
public final class RuleSettings {
    public record Key<T>(String name, Function<String, T> parse) {
        public static Key<String> text(String name) {
            return new Key<>(name, Function.identity());
        }

        public static Key<List<String>> list(String name) {
            return new Key<>(name, value -> Arrays.stream(value.split(","))
                    .map(String::strip).filter(item -> !item.isEmpty()).toList());
        }
    }

    private final Map<String, String> raw;
    private final Map<Key<?>, Object> parsed = new HashMap<>();

    public RuleSettings(Map<String, String> raw) {
        this.raw = Map.copyOf(raw);
    }

    public boolean contains(Key<?> key) {
        return raw.containsKey(key.name());
    }

    public <T> T get(Key<T> key) {
        return getOrDefault(key, null);
    }

    public <T> T getOrDefault(Key<T> key, T fallback) {
        String value = raw.get(key.name());
        if (value == null) {
            return fallback;
        }
        // キャッシュに書き込めるのは同じKey<T>の変換関数だけ。
        @SuppressWarnings("unchecked")
        T result = (T) parsed.computeIfAbsent(key, ignored -> key.parse().apply(value));
        return result;
    }
}
