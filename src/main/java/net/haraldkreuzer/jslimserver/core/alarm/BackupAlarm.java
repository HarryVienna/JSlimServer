package net.haraldkreuzer.jslimserver.core.alarm;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.tones.Tone;
import org.springframework.stereotype.Component;

/**
 * The sound of the backup alarm (Perl: Slim::Utils::Alarm _playFallback): the server's own sound
 * {@link Tone#BACKUP}, repeated until the alarm ends. Unlike Perl: not loop://&lt;server&gt;:&lt;port&gt;/html/
 * slim-backup-alarm.mp3, which the server fetched from itself over HTTP and which broke with a new address.
 */
@Component
public class BackupAlarm {

    private final Translations translations;

    public BackupAlarm(Translations translations) {
        this.translations = translations;
    }

    /** Perl: playlist play of the sound with the title BACKUP_ALARM */
    public RemoteEntry entry() {
        return new RemoteEntry(Tone.BACKUP.url(), translations.text(Tone.BACKUP.token()), null, 0);
    }
}
