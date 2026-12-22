package net.haraldkreuzer.jslimserver.core.player;

/**
 * The numbers a controller sent with its volume change, so that it knows its own change again (Perl:
 * $client->sequenceNumber, controllerSequenceId/Number); each may be null. They go with the next gain frame
 * ({@link Player#takeSequence}).
 */
public record VolumeSequence(Integer number, String controllerId, Integer controllerNumber) {

    public static final VolumeSequence NONE = new VolumeSequence(null, null, null);
}
