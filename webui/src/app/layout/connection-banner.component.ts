import { Component, inject } from '@angular/core';
import { ServerHealth } from '../core/api/server-health.service';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';

/** above everything while the server cannot be reached; Cometd keeps trying, the lists reload when it is back */
@Component({
  selector: 'app-connection-banner',
  imports: [TPipe, IconComponent],
  template: `
    @if (health.offline()) {
      <div class="connection-banner" role="alert">
        <app-icon name="offline" />
        <span>{{ 'connection.lost' | t }}</span>
        <app-icon name="loading" class="spin" />
      </div>
    }
  `
})
export class ConnectionBannerComponent {
  readonly health = inject(ServerHealth);
}
