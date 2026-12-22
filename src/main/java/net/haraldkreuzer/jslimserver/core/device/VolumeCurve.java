package net.haraldkreuzer.jslimserver.core.device;

/**
 * How a volume of 0–100 becomes dB (Perl: Squeezebox2::getVolumeParameters, getVolume): two straight lines of
 * different slopes that meet at the step point.
 *
 * @param totalVolumeRange dB at volume 0
 * @param stepPoint        number of steps, up from the bottom, where a 2nd volume ramp kicks in (negative: never)
 * @param stepFraction     fraction of totalVolumeRange where the alternate volume ramp kicks in
 * @param maximumVolume    dB at volume 100
 */
public record VolumeCurve(double totalVolumeRange, double stepPoint, double stepFraction, double maximumVolume) {

    /** Perl: Squeezebox2.pm — "a negative stepPoint ensures that the alternate (low level) ramp never kicks in" */
    public static final VolumeCurve SQUEEZEBOX2 = new VolumeCurve(-50, -1, 1, 0);

    /**
     * Perl: Boom.pm, SqueezePlay.pm — 74 dB over 100 steps; what would be 50% (-37 dB) is moved to the 25% position,
     * so 50% volume is reasonable and the lowest steps are really quiet.
     */
    public static final VolumeCurve BOOM = new VolumeCurve(-74, 25, .5, 0);

    /** Perl: Boom::getLineInVolumeParameters — the gain of the line in, up to +24 dB */
    public static final VolumeCurve BOOM_LINE_IN = new VolumeCurve(-74, 25, .5, 24);

    /** Perl: Squeezebox2::getVolume */
    public double decibels(double volume) {
        double stepdB = totalVolumeRange * stepFraction;

        // Equation for a line: y2 = m(x2 - x1) + y1
        double slopeHigh = (maximumVolume - stepdB) / (100 - stepPoint);
        double slopeLow = (stepdB - totalVolumeRange) / (stepPoint - 0);

        return volume > stepPoint
                ? slopeHigh * (volume - 100) + maximumVolume
                : slopeLow * volume + totalVolumeRange;
    }
}
