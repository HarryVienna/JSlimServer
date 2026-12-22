import { Injectable, signal } from '@angular/core';

/** Short messages at the bottom of the screen (shown by ModalsComponent) */
@Injectable({ providedIn: 'root' })
export class ToastService {
  readonly message = signal<string | null>(null);

  show(msg: string): void {
    this.message.set(msg);
    setTimeout(() => {
      if (this.message() === msg) {
        this.message.set(null);
      }
    }, 2800);
  }
}
