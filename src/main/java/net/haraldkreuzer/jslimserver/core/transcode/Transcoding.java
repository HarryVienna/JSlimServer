package net.haraldkreuzer.jslimserver.core.transcode;

import java.util.Set;

/**
 * The chosen way to the player (Perl: the $transcoder hash of getConvertCommand2).
 *
 * @param rule       the rule
 * @param streamMode how the input gets in ({@link Capability#STDIN}, {@link Capability#FILE})
 * @param used       the features the conversion uses (need + the wanted ones the rule has)
 */
public record Transcoding(TranscodeRule rule, Capability streamMode, Set<Capability> used) {

    /** The format the player gets (Perl: streamformat) */
    public String streamFormat() {
        return rule.target();
    }

    public boolean isPassthrough() {
        return rule.passthrough();
    }
}
