import { Component, computed, inject, signal } from '@angular/core';
import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDragMove, CdkDragPlaceholder, CdkDragPreview, CdkDropList } from '@angular/cdk/drag-drop';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { PlaceholderPipe } from '../core/ui/placeholder';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { FavoritesStore, dropIndex } from '../core/store/favorites.store';
import { FavoriteStation } from '../core/models/lms.models';
import { FavoriteDialogsComponent } from './favorite-dialogs.component';

/**
 * The favorites of a folder (/favorites, /favorites?folder=2.0): open a folder, drag a card at its grip. Nothing moves
 * aside while dragging: over the left or right half of a card a mark shows where it goes (before, behind), over the
 * middle of a folder the folder lights up and takes it, over a breadcrumb it goes to that level.
 */
/** where a dragged card goes: before/behind a card, into a folder, to a level of the breadcrumbs ('' the top) */
type DropTarget =
  | { kind: 'at'; index: number; side: 'before' | 'after' }
  | { kind: 'into'; folder: string }
  | { kind: 'level'; folder: string };

@Component({
  imports: [PlaceholderPipe, TPipe, IconComponent, CdkDropList, CdkDrag, CdkDragHandle, CdkDragPlaceholder, CdkDragPreview,
    FavoriteDialogsComponent],
  selector: 'app-favorites-view',
  styleUrl: './favorites-view.component.scss',
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div class="toolbar-title-group">
          @if (favs.trail().length) {
            <h1>{{ current() }}</h1>
            <div class="breadcrumbs">
              <!-- a favorite dropped on a breadcrumb goes to that level -->
              <button class="crumb-btn" data-drop-level="" [class.drop-into]="isLevel('')" (click)="open('')"><app-icon name="favorite" class="with-text" />{{ 'favorites.title' | t }}</button>
              @for (crumb of favs.trail(); track crumb.id; let last = $last) {
                <span class="crumb-sep">/</span>
                <button class="crumb-btn" [class.current]="last" [attr.data-drop-level]="last ? null : crumb.id" [class.drop-into]="isLevel(crumb.id)" (click)="open(crumb.id)">{{ crumb.title }}</button>
              }
            </div>
          } @else {
            <h1>{{ 'favorites.favoriten' | t: { p0: favs.favorites().length } }}</h1>
            <p class="view-subtitle">{{ 'favorites.gespeicherte-streams-alben-amp-playlists' | t }}</p>
          }
        </div>
        <div class="toolbar-controls">
          <button class="btn-secondary" (click)="favs.openAddFolderModal()">
            <app-icon name="folder" class="with-text" />{{ 'favorites.new-folder' | t }}
          </button>
          <button class="btn-primary" (click)="favs.openAddFavoriteModal()">
            <app-icon name="add" class="with-text" />{{ 'favorites.favorit-hinzufugen' | t }}
          </button>
        </div>
      </div>

      <div class="view-scroll-body">
        <!-- sorted by dragging a card at its grip (a click on the card plays it or opens the folder) -->
        <div
          class="favorites-list-grid"
          cdkDropList
          cdkDropListSortingDisabled
          (cdkDropListDropped)="dropped($event)">
          @for (fav of favs.favorites(); track fav.id; let i = $index) {
            <div
              class="station-card"
              [class.folder-card]="fav.type === 'folder'"
              [class.drop-into]="isInto(fav.id)"
              [class.insert-before]="isMark(i, 'before')"
              [class.insert-after]="isMark(i, 'after')"
              [class.just-moved]="justMoved() === i"
              [attr.data-index]="i"
              cdkDrag
              [cdkDragData]="fav"
              (cdkDragMoved)="moved($event)"
              (click)="activate(fav)">
              <div class="station-card drag-placeholder" *cdkDragPlaceholder></div>
              <!-- in the hand: small, so the folders of the bar stay in sight -->
              <div class="drag-chip" *cdkDragPreview>
                @if (fav.iconUrl && !brokenIcons().has(fav.iconUrl)) {
                  <img [src]="fav.iconUrl" alt="" />
                } @else {
                  <app-icon [name]="fav.type === 'radio' ? 'radio' : fav.type === 'folder' ? 'folder' : 'music'" />
                }
                <span>{{ fav.title }}</span>
              </div>
              <button
                type="button"
                class="drag-grip"
                cdkDragHandle
                (click)="$event.stopPropagation()"
                [title]="'favorites.ziehen-zum-sortieren' | t"
                [attr.aria-label]="'favorites.ziehen-zum-sortieren' | t">
                <app-icon name="grip" />
              </button>
              <div class="station-art" [style.background]="fav.id | placeholder">
                @if (fav.type !== 'folder' && !favs.trail().length) {
                  <span class="preset-num">#{{ i + 1 }}</span>
                }
                @if (fav.iconUrl && !brokenIcons().has(fav.iconUrl)) {
                  <img class="station-logo" [src]="fav.iconUrl" alt="" loading="lazy" (error)="iconFailed(fav.iconUrl)" />
                } @else {
                  <span class="station-icon"><app-icon [name]="fav.type === 'radio' ? 'radio' : fav.type === 'folder' ? 'folder' : 'music'" size="28" /></span>
                }
              </div>
              <div class="station-body">
                <h3>{{ fav.title }}</h3>
                <p>{{ fav.subtitle }}</p>
                @if (fav.type !== 'folder') {
                  <div class="station-url">{{ fav.url }}</div>
                }
              </div>
              <div class="station-actions">
                <button class="row-btn" (click)="$event.stopPropagation(); favs.openEditFavoriteModal(fav)" [title]="'favorites.favorit-bearbeiten' | t" [attr.aria-label]="'favorites.favorit-bearbeiten' | t"><app-icon name="edit" /></button>
                <button class="row-btn" (click)="$event.stopPropagation(); favs.deleteFavorite(fav)" [title]="'favorites.favorit-loschen' | t" [attr.aria-label]="'favorites.favorit-loschen' | t"><app-icon name="delete" /></button>
                @if (fav.type === 'folder') {
                  <span class="play-circle-btn open-folder" aria-hidden="true"><app-icon name="chevron-right" /></span>
                } @else {
                  <button class="play-circle-btn" [title]="'favorites.abspielen' | t" [attr.aria-label]="'favorites.abspielen' | t"><app-icon name="play" /></button>
                }
              </div>
            </div>
          } @empty {
            <div class="queue-empty">
              @if (favs.trail().length) {
                <p>{{ 'favorites.folder-empty' | t }}</p>
              } @else {
                <p>{{ 'favorites.noch-keine-favoriten-in-prefs' | t }}</p>
                <button class="btn-primary" (click)="favs.openAddFavoriteModal()"><app-icon name="add" class="with-text" />{{ 'favorites.ersten-favoriten-anlegen' | t }}</button>
              }
            </div>
          }
        </div>
      </div>

    </div>

    <app-favorite-dialogs />
  `
})
export class FavoritesViewComponent {
  readonly favs = inject(FavoritesStore);
  private router = inject(Router);
  /** the logos (by address) that could not be loaded: their cards show the symbol — the id of a card is its place */
  readonly brokenIcons = signal<Set<string>>(new Set());
  /** where the card would go if dropped now; none: it stays */
  readonly target = signal<DropTarget | null>(null);
  /** the index of the card that just landed (or of the folder it went into): it lights up for a moment */
  readonly justMoved = signal<number | null>(null);
  private justMovedTimer: ReturnType<typeof setTimeout> | undefined;

  /** the title of the open folder */
  readonly current = computed(() => this.favs.trail().at(-1)?.title ?? '');

  isInto(id: string): boolean {
    const t = this.target();
    return t?.kind === 'into' && t.folder === id;
  }

  isLevel(id: string): boolean {
    const t = this.target();
    return t?.kind === 'level' && t.folder === id;
  }

  /** the mark before or behind the card at this index */
  isMark(index: number, side: 'before' | 'after'): boolean {
    const t = this.target();
    return t?.kind === 'at' && t.index === index && t.side === side;
  }

  constructor() {
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(q => {
      const folder = q.get('folder') ?? '';
      this.favs.showFolder(/^\d+(\.\d+)*$/.test(folder) ? folder : '');
    });
  }

  /** a folder opens, anything else plays */
  activate(fav: FavoriteStation): void {
    if (fav.type === 'folder') this.open(fav.id);
    else this.favs.playFavorite(fav);
  }

  open(folder: string): void {
    this.router.navigate(['/favorites'], { queryParams: { folder: folder || null } });
  }

  /**
   * The card in the hand moved: what lies under the pointer. A breadcrumb takes it to its level; the middle of a
   * folder takes it in (not a folder into itself); else the half of a card says before or behind it. Over its own
   * place (or nothing) it stays.
   */
  moved(event: CdkDragMove<FavoriteStation>): void {
    const fav = event.source.data;
    const { x, y } = event.pointerPosition;
    const under = document.elementFromPoint(x, y);
    this.setTarget(this.targetAt(fav, under, x));
  }

  private targetAt(fav: FavoriteStation, under: Element | null, x: number): DropTarget | null {
    const level = under?.closest<HTMLElement>('[data-drop-level]')?.dataset['dropLevel'];
    if (level !== undefined) {
      return level !== fav.id && !level.startsWith(fav.id + '.') ? { kind: 'level', folder: level } : null;
    }
    const card = under?.closest<HTMLElement>('[data-index]');
    if (!card) return null;
    const index = Number(card.dataset['index']);
    const over = this.favs.favorites()[index];
    if (!over || over.id === fav.id) return null;
    const rect = card.getBoundingClientRect();
    const part = (x - rect.left) / rect.width;
    if (over.type === 'folder' && part > 0.3 && part < 0.7 && !over.id.startsWith(fav.id + '.')) {
      return { kind: 'into', folder: over.id };
    }
    return { kind: 'at', index, side: part < 0.5 ? 'before' : 'after' };
  }

  private setTarget(target: DropTarget | null): void {
    const now = this.target();
    if (JSON.stringify(now) !== JSON.stringify(target)) this.target.set(target);
  }

  /**
   * dropped: into the folder or level, or before/behind the card of the mark (the CDK reports the end of the drag
   * before the drop — the target is cleared here, not there)
   */
  dropped(event: CdkDragDrop<unknown>): void {
    const target = this.target();
    const fav = event.item.data as FavoriteStation;
    this.target.set(null);
    if (!target || !fav) return;
    if (target.kind !== 'at') {
      this.favs.moveTo(fav, target.folder);
      // the card has left the list at once: the folder is found at its place in what is left
      if (target.kind === 'into') {
        const folderAt = this.favs.favorites().findIndex(f => f.id === target.folder);
        if (folderAt >= 0) this.flash(folderAt);
      }
      return;
    }
    const from = this.favs.favorites().findIndex(f => f.id === fav.id);
    const to = dropIndex(from, target.side === 'before' ? target.index : target.index + 1);
    if (from >= 0 && to !== from) {
      this.favs.move(from, to);
      this.flash(to);
    }
  }

  private flash(index: number): void {
    clearTimeout(this.justMovedTimer);
    this.justMoved.set(null);
    queueMicrotask(() => this.justMoved.set(index));
    this.justMovedTimer = setTimeout(() => this.justMoved.set(null), 1000);
  }

  iconFailed(url: string): void {
    this.brokenIcons.update(set => new Set(set).add(url));
  }
}
