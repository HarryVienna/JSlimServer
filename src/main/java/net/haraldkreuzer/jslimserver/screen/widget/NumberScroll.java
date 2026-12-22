package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * A number key jumps in a list (Perl: Slim::Buttons::Common numberScroll, numberLetter, firstIndexOf): unsorted, the
 * digit is the position (1–9, 0 the tenth; more digits within the message time for longer lists); sorted, the key's
 * letter (pressed again: the next letter on the key) is searched. One per list, with Perl's lastDigitIndex,
 * lastDigitTime, lastLetterDigit, lastLetterIndex and lastLetterTime of the client.
 * <p>
 * TODO Perl: the estimated start and end of the scroll acceleration at the neighbouring letters (scrollParams).
 */
public final class NumberScroll {

    /** Perl: @numberLetters — the letters of each number key (the same as the upper case ones of INPUT.Text) */
    private static final List<List<String>> NUMBER_LETTERS = TextInput.NUMBER_LETTERS_UPPER;

    /** Perl: displaytexttimeout */
    private final Supplier<Duration> timeout;
    private int lastDigitIndex;
    private long lastDigitTime;
    private int lastLetterDigit = -1;
    private int lastLetterIndex;
    private long lastLetterTime;

    public NumberScroll(Supplier<Duration> timeout) {
        this.timeout = timeout;
    }

    /**
     * Perl: numberScroll($client, $digit, $listref, $sorted, $lookupsubref) — the position for the digit in a list of
     * this size; key: the text an entry is sorted by, null for an unsorted list
     */
    public int index(int digit, int size, IntFunction<String> key) {
        if (size <= 1) return 0;
        int i;
        if (key == null) {
            // If there are 10 items or less then jump straight to the requested item
            if (size <= 10) {
                i = Math.floorMod(digit - 1, 10);
            } else {
                long now = System.currentTimeMillis();
                // If the user hasn't pressed a button for the last 1.0 seconds then jump straight to the requested item
                if (lastDigitTime + timeout.get().toMillis() < now) i = Math.floorMod(digit - 1, 10);
                else i = lastDigitIndex * 10 + digit - 1;
                lastDigitIndex = Math.min(i, size - 1) + 1;
                lastDigitTime = now;
            }
            return Math.min(i, size - 1);
        }
        return firstIndexOf(letter(digit), key, size);
    }

    /** Perl: numberLetter — the first letter of the key, or the next one when the same key comes again in time */
    private String letter(int digit) {
        long now = System.currentTimeMillis();
        List<String> letters = NUMBER_LETTERS.get(digit);
        int index = digit != lastLetterDigit || lastLetterTime + timeout.get().toMillis() < now
                ? 0 : (lastLetterIndex + 1) % letters.size();
        lastLetterDigit = digit;
        lastLetterIndex = index;
        lastLetterTime = now;
        return letters.get(index);
    }

    /** Perl: firstIndexOf — a binary search for the letter, then back to the first entry that starts with it */
    static int firstIndexOf(String letter, IntFunction<String> key, int size) {
        int high = size;
        int low = -1;
        int i = -1;
        while (high - low > 1) {
            i = (high + low) / 2;
            int compared = letter.compareTo(first(key.apply(i)));
            if (compared == 0) break;
            if (compared < 0) high = i;
            else low = i;
        }
        // skip back to the first matching item.
        while (i > 0 && letter.equals(first(key.apply(i - 1)))) i--;
        return i;
    }

    private static String first(String text) {
        return text == null || text.isEmpty() ? "" : text.substring(0, 1).toUpperCase(Locale.ROOT);
    }
}
