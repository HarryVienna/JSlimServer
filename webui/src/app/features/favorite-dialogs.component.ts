import { Component, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { FavoritesStore } from '../core/store/favorites.store';

/** The dialogs of the favorites: a favorite or folder added or changed, a folder deleted with what it holds */
@Component({
  selector: 'app-favorite-dialogs',
  imports: [TPipe, IconComponent],
  host: { style: 'display: contents' },
  template: `
    <!-- ADD / EDIT FAVORITE OR FOLDER MODAL -->
    @if (favs.addFavoriteModalOpen()) {
      <div class="popover-backdrop" (click)="favs.addFavoriteModalOpen.set(false)"></div>
      <div class="floating-modal">
        <div class="modal-head">
          <h3>
            <app-icon [name]="favs.editingFavorite() ? 'edit' : favs.newIsFolder() ? 'folder' : 'add'" class="with-text" />
            {{ (favs.editingFavorite()
                  ? (favs.newIsFolder() ? 'favorite-dialogs.edit-folder' : 'favorite-dialogs.edit-favorite')
                  : (favs.newIsFolder() ? 'favorite-dialogs.new-folder' : 'favorite-dialogs.new-favorite')) | t }}
          </h3>
          <button class="icon-btn-sm" [title]="'favorite-dialogs.schliessen' | t" [attr.aria-label]="'favorite-dialogs.schliessen' | t" (click)="favs.addFavoriteModalOpen.set(false)"><app-icon name="close" /></button>
        </div>
        <div class="form-row" style="margin-bottom: 0.75rem;">
          <label for="fav-title">{{ (favs.newIsFolder() ? 'favorite-dialogs.folder-name' : 'favorite-dialogs.titel-name') | t }}</label>
          <input
            id="fav-title"
            type="text"
            [placeholder]="(favs.newIsFolder() ? 'favorite-dialogs.folder-placeholder' : 'favorite-dialogs.z-b-bayern-3-oder') | t"
            [value]="favs.newFavoriteTitle()"
            (input)="favs.newFavoriteTitle.set($any($event.target).value)"
            (keydown.enter)="favs.newIsFolder() && favs.confirmAddFavorite()" />
        </div>
        @if (!favs.newIsFolder()) {
          <div class="form-row" style="margin-bottom: 0.75rem;">
            <label for="fav-url">{{ 'favorite-dialogs.stream-url-oder-pfad' | t }}</label>
            <input
              id="fav-url"
              type="text"
              [placeholder]="'favorite-dialogs.https' | t"
              [value]="favs.newFavoriteUrl()"
              (input)="favs.newFavoriteUrl.set($any($event.target).value)"
              (keydown.enter)="favs.confirmAddFavorite()" />
          </div>
        }
        <div class="form-row" style="margin-bottom: 1rem;">
          <label for="fav-folder">{{ 'favorite-dialogs.folder' | t }}</label>
          <select id="fav-folder" [value]="favs.newFavoriteFolder()" (change)="favs.newFavoriteFolder.set($any($event.target).value)">
            @for (f of favs.foldersForDialog(); track f.id) {
              <option [value]="f.id" [selected]="f.id === favs.newFavoriteFolder()">{{ indent(f.depth) }}{{ f.title }}</option>
            }
          </select>
        </div>
        <div style="display: flex; justify-content: flex-end; gap: 0.5rem;">
          <button class="btn-secondary-sm" (click)="favs.addFavoriteModalOpen.set(false)">{{ 'favorite-dialogs.abbrechen' | t }}</button>
          <button class="btn-primary" (click)="favs.confirmAddFavorite()">{{ favs.editingFavorite() ? ('common.save' | t) : ('common.add' | t) }}</button>
        </div>
      </div>
    }

    <!-- DELETE A FOLDER: its favorites go with it -->
    @if (favs.confirmDelete(); as folder) {
      <div class="popover-backdrop" (click)="favs.confirmDelete.set(null)"></div>
      <div class="floating-modal" role="alertdialog" aria-modal="true">
        <div class="modal-head">
          <h3><app-icon name="delete" class="with-text" />{{ 'favorite-dialogs.delete-folder' | t }}</h3>
          <button class="icon-btn-sm" [title]="'favorite-dialogs.schliessen' | t" [attr.aria-label]="'favorite-dialogs.schliessen' | t" (click)="favs.confirmDelete.set(null)"><app-icon name="close" /></button>
        </div>
        <p style="margin: 0 0 1rem;">{{ 'favorite-dialogs.delete-folder-question' | t: { p0: folder.title } }}</p>
        <div style="display: flex; justify-content: flex-end; gap: 0.5rem;">
          <button class="btn-secondary-sm" (click)="favs.confirmDelete.set(null)">{{ 'favorite-dialogs.abbrechen' | t }}</button>
          <button class="btn-primary danger" (click)="favs.confirmDeleteFolder()">{{ 'favorite-dialogs.delete' | t }}</button>
        </div>
      </div>
    }
  `
})
export class FavoriteDialogsComponent {
  readonly favs = inject(FavoritesStore);

  /** a folder below another one, indented in the list of folders */
  indent(depth: number): string {
    return '  '.repeat(Math.max(0, depth - 1)) + (depth > 1 ? '└ ' : '');
  }
}
