import { Component, OnInit, inject } from '@angular/core';
import { ListStateComponent } from '../core/ui/list-state.component';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { LibraryStore } from '../core/store/library.store';
import { DurationPipe } from '../core/ui/format.pipes';

@Component({
  selector: 'app-folders-view',
  styleUrl: './folders-view.component.scss',
  imports: [ListStateComponent, TPipe, IconComponent, DurationPipe],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div class="toolbar-title-group">
          <h1>{{ 'folders.musikordner' | t }}</h1>
          <p class="view-subtitle">{{ 'folders.direktes-browsen-im-dateisystem-mediafol' | t }}</p>
          <div class="breadcrumbs">
            @for (crumb of lib.folderBreadcrumbs(); track crumb.id; let i = $index) {
              <button class="crumb-btn" (click)="lib.navigateBreadcrumb(i)">
                <app-icon name="folder" /> {{ crumb.name }}
              </button>
              @if (i < lib.folderBreadcrumbs().length - 1) {
                <span class="crumb-sep">/</span>
              }
            }
          </div>
        </div>
      </div>

      <div class="view-scroll-body">
        <div class="folder-list">
          @for (item of lib.folderEntries(); track item.id) {
            <div class="folder-row" (click)="lib.enterFolder(item)">
              <span class="f-icon"><app-icon [name]="item.type === 'folder' ? 'folder' : 'music'" size="20" /></span>
              <div class="f-info">
                <div class="f-name">{{ item.name }}</div>
                <div class="f-meta">{{ item.meta }}</div>
              </div>
              @if (item.duration) {
                <span class="f-dur">{{ (item.duration | duration) }}</span>
              }
              <div class="list-actions" (click)="$event.stopPropagation()">
                @if (item.track; as tr) {
                  <button class="row-btn" (click)="$event.stopPropagation(); ui.openTrackDetails(tr)" [title]="'folders.technische-details-anzeigen' | t" [attr.aria-label]="'folders.technische-details-anzeigen' | t"><app-icon name="info" /></button>
                }
                <button class="row-btn" (click)="$event.stopPropagation(); lib.playFolderEntry(item, 'insert')" [title]="'folders.als-nachstes-abspielen' | t" [attr.aria-label]="'folders.als-nachstes-abspielen' | t"><app-icon name="play-next" /></button>
                <button class="row-btn" (click)="$event.stopPropagation(); lib.playFolderEntry(item, 'add')" [title]="'folders.ans-ende-der-queue' | t" [attr.aria-label]="'folders.ans-ende-der-queue' | t"><app-icon name="add" /></button>
                <button class="row-btn" (click)="$event.stopPropagation(); lib.playFolderEntry(item, 'load')" [title]="'folders.sofort-abspielen' | t" [attr.aria-label]="'folders.sofort-abspielen' | t"><app-icon name="play" /></button>
              </div>
            </div>
          }
        </div>
        <!-- the level: on its way, failed or empty -->
        <app-list-state [status]="lib.foldersStatus()" [count]="lib.folderEntries().length" (retry)="lib.reloadList('folders')" />
      </div>
    </div>
  `
})
export class FoldersViewComponent implements OnInit {
  ngOnInit(): void {
    this.lib.ensureFolders();
  }

  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
}
