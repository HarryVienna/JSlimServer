import { Component, OnInit, computed, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent, IconName } from '../core/ui/icon.component';
import { MixType, RandomMixStore } from '../core/store/randommix.store';

/** One kind of mix: its icon and its colour */
interface MixChoice {
  type: MixType;
  icon: IconName;
  colour: string;
}

/**
 * Random Mix: the four mixes of the active player, the entry that ends the mix that goes on, and the genres the mixes
 * take (the same commands as the Radio's menu: randomplay, randomplaygenrelist, randomplaychoosegenre). How many tracks
 * a mix keeps are server settings (Einstellungen › Random Mix).
 */
@Component({
  selector: 'app-randommix-view',
  imports: [TPipe, IconComponent],
  host: { style: 'display: contents' },
  styleUrl: './randommix-view.component.scss',
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div>
          <h1>{{ 'randommix.title' | t }}</h1>
          <p class="view-subtitle">{{ 'randommix.subtitle' | t }}</p>
        </div>
      </div>

      <div class="view-scroll-body">
        <div class="compact-list">
          @for (mix of mixes; track mix.type) {
            <div class="list-row" [class.playing]="store.active() === mix.type" (click)="store.start(mix.type)">
              <div class="list-avatar" [style.background]="mix.colour"><app-icon [name]="mix.icon" /></div>
              <div class="list-primary">
                <div class="list-title">{{ 'randommix.' + mix.type | t }}</div>
                <div class="list-sub">{{ (store.active() === mix.type ? 'randommix.playing' : 'randommix.' + mix.type + '-desc') | t }}</div>
              </div>
              <div class="list-actions">
                <button class="row-btn" (click)="$event.stopPropagation(); store.start(mix.type)" [title]="'randommix.start' | t" [attr.aria-label]="'randommix.start' | t"><app-icon name="play" /></button>
              </div>
            </div>
          }
          @if (store.active()) {
            <div class="list-row" (click)="store.stop()">
              <div class="list-avatar stop"><app-icon name="close" /></div>
              <div class="list-primary">
                <div class="list-title">{{ 'randommix.stop' | t }}</div>
                <div class="list-sub">{{ 'randommix.stop-desc' | t }}</div>
              </div>
            </div>
          }
        </div>

        <div class="genre-head">
          <div>
            <h2>{{ 'randommix.genres' | t }}</h2>
            <p class="view-subtitle">{{ 'randommix.genres-desc' | t: { p0: included(), p1: store.genres().length } }}</p>
          </div>
          <div class="genre-buttons">
            <button class="btn-secondary" (click)="store.setAllGenres(true)">{{ 'randommix.select-all' | t }}</button>
            <button class="btn-secondary" (click)="store.setAllGenres(false)">{{ 'randommix.select-none' | t }}</button>
          </div>
        </div>
        <div class="genre-grid">
          @for (genre of store.genres(); track genre.name) {
            <label class="check-item">
              <input type="checkbox" [checked]="genre.included" (change)="store.setGenre(genre, $any($event.target).checked)" />
              <span>{{ genre.name }}</span>
            </label>
          }
        </div>
      </div>
    </div>
  `
})
export class RandomMixViewComponent implements OnInit {
  readonly store = inject(RandomMixStore);

  /** Perl's order of the mixes */
  readonly mixes: MixChoice[] = [
    { type: 'track', icon: 'music', colour: 'linear-gradient(135deg, #8b5cf6, #6d28d9)' },
    { type: 'album', icon: 'album', colour: 'linear-gradient(135deg, #f59e0b, #b45309)' },
    { type: 'contributor', icon: 'artists', colour: 'linear-gradient(135deg, #ec4899, #be185d)' },
    { type: 'year', icon: 'random', colour: 'linear-gradient(135deg, #10b981, #047857)' }
  ];

  readonly included = computed(() => this.store.genres().filter(g => g.included).length);

  ngOnInit(): void {
    this.store.show();
  }
}
