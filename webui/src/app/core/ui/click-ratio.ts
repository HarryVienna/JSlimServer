/** where a click hit the element it is bound to, from its left edge: 0 … 1 (a progress bar) */
export function clickRatio(event: MouseEvent): number {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect();
  return rect.width > 0 ? (event.clientX - rect.left) / rect.width : 0;
}
