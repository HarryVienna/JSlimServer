import { Component, OnInit, inject, signal } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { PlayerStore } from '../core/store/player.store';
import { AlarmsStore } from '../core/store/alarms.store';
import { DayLabelPipe } from '../core/ui/format.pipes';
import { AlarmEntry } from '../core/models/lms.models';
import { SchemaFormComponent } from '../core/ui/schema-form.component';

@Component({
  selector: 'app-alarms-view',
  styleUrl: './alarms-view.component.scss',
  imports: [TPipe, IconComponent, DayLabelPipe, SchemaFormComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div>
          <h1>{{ 'alarms.wecker-amp-sleep-timer' | t }}</h1>
          <p class="view-subtitle">{{ 'alarms.wecker-im-kern-core-alarm' | t }} <strong>{{ player.activePlayer().name }}</strong></p>
        </div>
        <button class="btn-primary" (click)="alarmStore.addLiveAlarm()"><app-icon name="add" class="with-text" />{{ 'alarms.neuer-wecker' | t }}</button>
      </div>

      <div class="view-scroll-body">
        @if (alarmStore.settingsForm(); as form) {
          <section class="alarm-general" [attr.aria-label]="form.title">
            <app-schema-form [fields]="form.fields" [values]="alarmStore.settingsValues()"
              [errors]="alarmStore.settingsErrors()" [compact]="true"
              (save)="alarmStore.setSetting($event.key, $event.value)" />
          </section>
        }
        <div class="alarms-grid" [class.all-off]="alarmStore.allOff()">
          @for (alarm of alarmStore.alarms(); track alarm.id) {
            <div class="alarm-card" [class.disabled]="!alarm.enabled">
              <div class="alarm-top">
                <div class="alarm-time">
                  <input
                    type="time"
                    [value]="alarm.time"
                    (change)="alarmStore.updateAlarmTime(alarm, $any($event.target).value)" />
                  <span class="uhr">{{ 'alarms.uhr' | t }}</span>
                </div>
                <div class="alarm-controls">
                  <label class="toggle-switch">
                    <input type="checkbox" [checked]="alarm.enabled" (change)="alarmStore.toggleAlarm(alarm)" />
                    <span class="slider"></span>
                  </label>
                  <button class="icon-btn-sm" (click)="alarmStore.deleteAlarm(alarm)" [title]="'alarms.wecker-loschen' | t" [attr.aria-label]="'alarms.wecker-loschen' | t"><app-icon name="delete" /></button>
                </div>
              </div>
              <div class="alarm-sound">
                <app-icon name="music" />
                @if (alarmStore.sounds().length) {
                  <select
                    [attr.aria-label]="'alarms.weckklang' | t"
                    [title]="'alarms.weckklang' | t"
                    (change)="alarmStore.updateAlarmSound(alarm, $any($event.target).value)">
                    @if (alarmStore.isUnknownSound(alarm)) {
                      <option [value]="alarm.url" selected>{{ alarm.soundName }}</option>
                    }
                    @for (group of alarmStore.sounds(); track group.name) {
                      <optgroup [label]="group.name">
                        @for (sound of group.sounds; track sound.value) {
                          <option [value]="sound.value" [selected]="sound.value === alarm.url">{{ sound.title }}</option>
                        }
                      </optgroup>
                    }
                  </select>
                } @else {
                  <span class="sound-name">{{ alarmStore.soundTitle(alarm) }}</span>
                }
              </div>
              <div class="alarm-row">
                <app-icon name="shuffle" />
                <select
                  [attr.aria-label]="'alarms.zufallswiedergabe' | t"
                  [title]="'alarms.zufallswiedergabe' | t"
                  (change)="alarmStore.updateAlarmShuffle(alarm, +$any($event.target).value)">
                  <option [value]="0" [selected]="alarm.shuffleMode === 0">{{ 'alarms.shuffle-off' | t }}</option>
                  <option [value]="1" [selected]="alarm.shuffleMode === 1">{{ 'alarms.shuffle-tracks' | t }}</option>
                  <option [value]="2" [selected]="alarm.shuffleMode === 2">{{ 'alarms.shuffle-albums' | t }}</option>
                </select>
              </div>
              <div class="alarm-row">
                <app-icon name="volume" />
                <input
                  type="range" min="0" max="100" step="1"
                  [value]="alarm.volume"
                  [attr.aria-label]="'alarms.lautstarke' | t"
                  (input)="draggedVolume.set({ id: alarm.id, volume: +$any($event.target).value })"
                  (change)="saveVolume(alarm, +$any($event.target).value)" />
                <span class="row-value">{{ shownVolume(alarm) }}%</span>
              </div>
              <label class="alarm-row check">
                <input type="checkbox" [checked]="alarm.repeat" (change)="alarmStore.toggleRepeat(alarm)" />
                <span>{{ 'alarms.wiederholen' | t }}</span>
              </label>
              <div class="alarm-days">
                @for (d of [1,2,3,4,5,6,0]; track d) {
                  <button
                    type="button"
                    class="day-chip"
                    [class.active]="alarm.days.includes(d)"
                    [attr.aria-pressed]="alarm.days.includes(d)"
                    (click)="alarmStore.toggleAlarmDay(alarm, d)"
                    [title]="'alarms.wochentag-umschalten' | t">
                    {{ (d | dayLabel) }}
                  </button>
                }
              </div>
            </div>
          } @empty {
            <div class="queue-empty">
              <p>{{ 'alarms.fur-sind-aktuell-keine-wecker' | t: { p0: player.activePlayer().name } }}</p>
              <button class="btn-primary" (click)="alarmStore.addLiveAlarm()"><app-icon name="add" class="with-text" />{{ 'alarms.neuen-wecker-anlegen' | t }}</button>
            </div>
          }
        </div>
      </div>
    </div>
  `
})
export class AlarmsViewComponent implements OnInit {
  ngOnInit(): void {
    this.alarmStore.show();
  }

  readonly player = inject(PlayerStore);
  readonly alarmStore = inject(AlarmsStore);

  /** The volume of the slider being dragged: shown at once, saved when it is let go */
  readonly draggedVolume = signal<{ id: string; volume: number } | null>(null);

  shownVolume(alarm: AlarmEntry): number {
    const dragged = this.draggedVolume();
    return dragged?.id === alarm.id ? dragged.volume : alarm.volume;
  }

  saveVolume(alarm: AlarmEntry, volume: number): void {
    this.draggedVolume.set(null);
    this.alarmStore.updateAlarmVolume(alarm, volume);
  }
}
