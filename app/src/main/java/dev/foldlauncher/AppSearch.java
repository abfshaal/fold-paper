package dev.foldlauncher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Ranking is shared by the visible list and the Enter target. No separate suggestion. */
public final class AppSearch {
    public interface Item {
        String label();
        String id();
        int launches();
        /** Persisted launch order; zero means no recency recorded yet. */
        long lastOpened();
    }

    public static <T extends Item> List<T> rank(List<T> apps, String query) {
        String needle = normalize(query);
        List<T> results = new ArrayList<>();
        for (T app : apps) {
            if (needle.isEmpty() || normalize(app.label()).contains(needle)) results.add(app);
        }
        Comparator<T> order = needle.isEmpty()
                ? Comparator.comparingLong((T app) -> app.lastOpened()).reversed()
                : Comparator.<T>comparingInt(app -> matchTier(app.label(), needle))
                        .thenComparing(Comparator.comparingInt((T app) -> app.launches()).reversed());
        results.sort(order.thenComparing(app -> normalize(app.label())).thenComparing(Item::id));
        return results;
    }

    private static int matchTier(String label, String needle) {
        String name = normalize(label);
        if (needle.isEmpty() || name.equals(needle)) return 0;
        return name.startsWith(needle) ? 1 : 2;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private AppSearch() {}
}
