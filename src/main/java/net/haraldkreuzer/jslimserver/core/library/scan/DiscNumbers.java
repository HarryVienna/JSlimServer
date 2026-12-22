package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.format.TrackTags;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The disc of a track and the number of discs, of the tags of a file or a cue sheet (Perl: _preCheckAttributes): whole
 * numbers other than 0, up to 254; DISC "1/2" is disc 1 of 2
 *
 * @param disc  DISC, null without
 * @param discs DISCC, null without
 */
record DiscNumbers(Integer disc, Integer discs) {

    private static final Pattern DISC_OF = Pattern.compile("^(\\d+)[-/](\\d+)$");

    static DiscNumbers of(TrackTags tags) {
        String disc = tags.first("DISC").map(String::trim).orElse("");
        Optional<Integer> discs = number(tags.first("DISCC").orElse(null));
        Matcher of = DISC_OF.matcher(disc);
        if (of.matches()) {
            disc = of.group(1);
            discs = discs.or(() -> number(of.group(2)));
        }
        return new DiscNumbers(number(disc).orElse(null), discs.orElse(null));
    }

    private static Optional<Integer> number(String value) {
        return TrackImport.wholeNumber(value).map(n -> Math.min(n, 254));
    }
}
