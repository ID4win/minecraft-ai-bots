package com.frontiercore.bots;
import java.util.*;
import java.util.regex.Pattern;

final class Conversation {
    private static final Pattern PUNCT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final LinkedHashMap<String,Long> publicLines = new LinkedHashMap<>();
    static String separator(boolean dm) { return dm ? ":dm:" : ":public:"; }
    static boolean repeated(String text, Set<String> pending) {
        return repeatedAt(text, pending, System.nanoTime());
    }
    static synchronized boolean repeatedAt(String text, Set<String> pending, long now) {
        String key = PUNCT.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
        Long previous = publicLines.get(key);
        // Short universal words (gg, lol, ?, w, l) may recur quickly; a full phrase is held off for
        // ~10 min so the same comment doesn't resurface from a different bot minutes later.
        long window = key.length() <= 4 ? 12_000_000_000L : 600_000_000_000L;
        if (previous != null && now - previous < window) {
            pending.remove(text);
            return true;
        }
        publicLines.remove(key);
        publicLines.put(key, now);
        if (publicLines.size() > 1500) publicLines.remove(publicLines.keySet().iterator().next());
        return false;
    }
}
