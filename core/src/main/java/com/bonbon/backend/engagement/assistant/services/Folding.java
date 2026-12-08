package com.bonbon.backend.engagement.assistant.services;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;

/** How the assistant compares text: lower case, no accents, "đ" as "d", words of letters and digits only. */
final class Folding {

    private Folding() {
    }

    static List<String> words(String text) {
        if (text == null) {
            return List.of();
        }
        String folded = Normalizer.normalize(text.toLowerCase().replace('đ', 'd'), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return Arrays.stream(folded.split("[^a-z0-9]+")).filter(w -> !w.isEmpty()).toList();
    }

    /** The folded words joined by single spaces, padded with a space on each side so " phrase " finds whole words. */
    static String padded(String text) {
        return " " + String.join(" ", words(text)) + " ";
    }

    /** The same question asked twice gets the same key: folded words, at most 200 characters. */
    static String key(String text) {
        String key = String.join(" ", words(text));
        return key.length() > 200 ? key.substring(0, 200) : key;
    }

    static boolean hasAny(String padded, List<String> phrases) {
        return phrases.stream().anyMatch(p -> padded.contains(" " + p + " "));
    }
}
