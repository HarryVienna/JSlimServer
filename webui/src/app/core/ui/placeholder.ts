import { Pipe, PipeTransform } from '@angular/core';

/** the colours of a picture that is missing (a cover, an artist, a station): presentation, not data */
const GRADIENTS = [
  'linear-gradient(135deg, #1e293b 0%, #0284c7 100%)',
  'linear-gradient(135deg, #0f172a 0%, #334155 45%, #f59e0b 100%)',
  'linear-gradient(135deg, #311042 0%, #be123c 100%)',
  'linear-gradient(135deg, #111827 0%, #065f46 55%, #10b981 100%)',
  'linear-gradient(135deg, #1e1b4b 0%, #1d4ed8 60%, #38bdf8 100%)',
  'linear-gradient(135deg, #431407 0%, #ea580c 45%, #facc15 100%)'
];

/** the same gradient for the same id, so a list keeps its colours */
export function placeholderGradient(id: number | string): string {
  const n = typeof id === 'number' ? id : [...String(id)].reduce((h, c) => (h * 31 + c.charCodeAt(0)) | 0, 0);
  return GRADIENTS[Math.abs(n) % GRADIENTS.length];
}

/** {{ item.id | placeholder }}: the gradient of a missing picture */
@Pipe({ name: 'placeholder' })
export class PlaceholderPipe implements PipeTransform {
  transform(id: number | string): string {
    return placeholderGradient(id);
  }
}
