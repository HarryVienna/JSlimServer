/**
 * The domain events: what changed in a player or the server, published over Spring's
 * {@code ApplicationEventPublisher} where the state changes (not in the command that caused it), so that IR, Jive,
 * apps, the alarm and the playback engine are treated alike. They replace Perl's notify with string filters. The
 * events belong to the core and may change freely; the LMS names of the notifications are made by control, and the
 * plugins listen to the events themselves.
 */
@NamedInterface("event")
package net.haraldkreuzer.jslimserver.core.event;

import org.springframework.modulith.NamedInterface;
