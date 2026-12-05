package io.github.gurmilansdev.bankingsim.identity.application;

import java.text.BreakIterator;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import io.github.gurmilansdev.bankingsim.platform.directory.AccountHolders;
import org.jspecify.annotations.Nullable;

/**
 * How a holder's name is shown (DI-33, API specification §10.2): in full to the holder, masked to
 * everyone else as the first word, then the initial of the last word and a full stop. "Maria Grazia
 * De Luca" becomes "Maria L.".
 *
 * <p>There is only one free-text field, {@code full_name}, and it cannot say which words are the
 * surname: the rule is a convention, not a parse. Where it cannot apply, the result reveals less,
 * never more: a single word gives only its initial, and a name without visible characters gives
 * {@link AccountHolders#UNKNOWN_HOLDER}.
 */
final class HolderNameMasking {

    // Any Unicode white space, the no-break space included (String.strip would keep it).
    private static final Pattern WHITE_SPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern CONTROL = Pattern.compile("\\p{Cc}");

    // Invisible format characters, among them the bidirectional overrides: in a name shown to
    // confirm a payee they could make one name look like another. Removed from masked names only.
    private static final Pattern FORMAT = Pattern.compile("\\p{Cf}");

    private HolderNameMasking() {
    }

    /** The holder's own name: trimmed, with single spaces between words. */
    static String full(@Nullable String fullName) {
        List<String> words = words(fullName, false);
        return words.isEmpty() ? AccountHolders.UNKNOWN_HOLDER : String.join(" ", words);
    }

    /** Someone else's name: "Mario R."; a single word gives only "M.". */
    static String masked(@Nullable String fullName) {
        List<String> words = words(fullName, true);
        if (words.isEmpty()) {
            return AccountHolders.UNKNOWN_HOLDER;
        }
        if (words.size() == 1) {
            return initial(words.getFirst()) + ".";
        }
        return words.getFirst() + " " + initial(words.getLast()) + ".";
    }

    private static List<String> words(@Nullable String fullName, boolean removeFormatCharacters) {
        if (fullName == null) {
            return List.of();
        }
        // NFC: "É" written as "E" plus a combining accent becomes one character, so it is one initial.
        String text = CONTROL.matcher(Normalizer.normalize(fullName, Normalizer.Form.NFC)).replaceAll(" ");
        if (removeFormatCharacters) {
            text = FORMAT.matcher(text).replaceAll("");
        }
        return Arrays.stream(WHITE_SPACE.split(text)).filter(word -> !word.isEmpty()).toList();
    }

    /** The first character as a reader sees it: a letter with its accents, a whole emoji, a surrogate pair. */
    private static String initial(String word) {
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(word);
        return word.substring(0, characters.next());
    }
}
