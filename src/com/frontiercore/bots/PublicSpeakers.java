package com.frontiercore.bots;
import java.util.*;
final class PublicSpeakers {
    private static final LinkedHashSet<Object> recent=new LinkedHashSet<>();
    static void heard(Object speaker) {
        recent.remove(speaker);
        recent.add(speaker);
        if(recent.size()>8) recent.remove(recent.iterator().next());
    }
    static double score(double original,Object speaker) {
        if(original<=0.12 || !recent.contains(speaker)) return original;
        return 0.12+(original-0.12)*0.10;
    }
    static void prioritize(List<Object> shuffled) {
        // Stable partition preserves the original random order within each group.
        Collections.sort(shuffled, Comparator.comparingInt(s -> recent.contains(s) ? 1 : 0));
    }
}
