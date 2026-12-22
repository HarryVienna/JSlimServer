import { Pipe, PipeTransform, inject } from '@angular/core';
import { I18nService } from '../i18n/i18n.service';
import { placeholderGradient } from './placeholder';

const FALLBACK_COVER = 'linear-gradient(135deg, #0ea5e9, #1e1b4b)';

/** 245 → "4:05" */
export function formatSeconds(sec: number | undefined): string {
  if (!sec || sec < 0) return '0:00';
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, '0')}`;
}

@Pipe({ name: 'duration' })
export class DurationPipe implements PipeTransform {
  transform(sec: number | undefined): string {
    return formatSeconds(sec);
  }
}

/** not pure: the digits are grouped as the language does, a change of it shows at once */
@Pipe({ name: 'fileSize', pure: false })
export class FileSizePipe implements PipeTransform {
  private i18n = inject(I18nService);

  transform(bytes: number | undefined): string {
    if (!bytes) return '—';
    const mb = bytes / (1024 * 1024);
    return `${mb.toFixed(2)} MB (${bytes.toLocaleString(this.i18n.t('common.locale'))} Bytes)`;
  }
}

@Pipe({ name: 'sampleRate' })
export class SampleRatePipe implements PipeTransform {
  transform(hz: number | undefined): string {
    if (!hz) return '—';
    return `${(hz / 1000).toFixed(1).replace('.0', '')} kHz`;
  }
}

/** The CSS background of a cover: the image, else its gradient */
@Pipe({ name: 'coverStyle' })
export class CoverStylePipe implements PipeTransform {
  transform(item: { id?: number | string; coverUrl?: string } | null | undefined): string {
    if (!item) return FALLBACK_COVER;
    if (item.coverUrl) return `center / cover no-repeat url("${item.coverUrl}")`;
    return item.id !== undefined ? placeholderGradient(item.id) : FALLBACK_COVER;
  }
}

/** 0 → "So", 1 → "Mo" … (LMS: 0 = Sunday); not pure: a change of the language shows at once */
@Pipe({ name: 'dayLabel', pure: false })
export class DayLabelPipe implements PipeTransform {
  private i18n = inject(I18nService);

  transform(d: number): string {
    return this.i18n.t('common.day-' + (d % 7));
  }
}
