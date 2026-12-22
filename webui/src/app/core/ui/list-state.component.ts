import { Component, input, output } from '@angular/core';
import { TPipe } from '../i18n/t.pipe';
import { IconComponent } from './icon.component';
import type { DetailStatus } from '../models/load-status';

/**
 * What a list shows instead of its entries: loading while it has none yet, a failure with "try again", or that
 * it is empty (also: what a page names is not on the server, notFound). With entries it shows nothing — a list that
 * is loaded anew keeps showing the old ones.
 */
@Component({
  selector: 'app-list-state',
  imports: [TPipe, IconComponent],
  template: `
    @if (count() === 0) {
      @switch (status()) {
        @case ('loading') {
          <div class="list-state" role="status">
            <app-icon name="loading" class="spin" />
            <span>{{ 'list-state.loading' | t }}</span>
          </div>
        }
        @case ('error') {
          <div class="list-state error" role="alert">
            <app-icon name="warning" />
            <span>{{ 'list-state.failed' | t }}</span>
            <button class="btn-secondary-sm" (click)="retry.emit()">{{ 'list-state.retry' | t }}</button>
          </div>
        }
        @default {
          <div class="list-state">
            <span>{{ (emptyText() ?? 'list-state.empty') | t }}</span>
          </div>
        }
      }
    }
  `
})
export class ListStateComponent {
  readonly status = input.required<DetailStatus>();
  readonly count = input.required<number>();
  /** the text of an empty list (a key) */
  readonly emptyText = input<string>();
  readonly retry = output<void>();
}
