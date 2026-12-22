import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { PluginInfo } from '../../core/models/lms.models';
import { SettingAnswer } from '../../core/models/settings-schema';
import { PlayerStore } from '../../core/store/player.store';
import { PluginSchema, PluginsStore, SchemaAction } from '../../core/store/plugins.store';
import { ToastService } from '../../core/toast.service';
import { PluginSettingsComponent } from './plugin-settings.component';

/** Standalone plugin actions are rendered as buttons without duplicating field-bound add/remove actions. */
describe('PluginSettingsComponent', () => {
  const plugin: PluginInfo = {
    id: 'spotify',
    name: 'Spotify Connect',
    description: 'Spotify Connect',
    enabled: true,
    active: true,
    menus: [],
    settings: []
  };

  const schema: PluginSchema = {
    id: 'spotify',
    active: 1,
    areas: [
      {
        id: 'plugins/spotify',
        scope: 'server',
        title: 'Spotify Connect',
        fields: [
          { key: 'apiKey', type: 'secret', label: 'API Key', add: 'setApiKey', remove: 'clearApiKey' }
        ]
      }
    ],
    actions: [
      { name: 'setApiKey', title: 'Set API key', scope: 'server', params: [{ key: 'apiKey', type: 'secret' }] },
      { name: 'clearApiKey', title: 'Clear API key', scope: 'server', params: [] },
      { name: 'status', title: 'Check status', scope: 'server', params: [] },
      { name: 'updateSoloist', title: 'Update Soloist binary', scope: 'server', params: [] },
      { name: 'pair', title: 'Pair with code', scope: 'server', params: [{ key: 'code', type: 'string' }] }
    ]
  };

  function setup(runResult: SettingAnswer = { ok: true, message: 'Updated', fieldErrors: {} }) {
    const ran: { action: SchemaAction; params: Record<string, string> }[] = [];
    const toasts: string[] = [];

    const mockPlugins = {
      plugins: signal([plugin]),
      selectedId: signal<string | null>('spotify'),
      schema: signal<PluginSchema | null>(schema),
      values: signal<{ server?: Record<string, unknown>; player?: Record<string, unknown> }>({
        server: { apiKey: { set: 1 } }
      }),
      canRestart: signal(false),
      errorsOf: () => ({}),
      choicesOf: () => [],
      action: (name?: string) => schema.actions.find(a => a.name === name),
      setEnabled: () => {},
      setValue: async () => {},
      restartServer: () => {},
      runAction: async (action: SchemaAction, params: Record<string, string>) => {
        ran.push({ action, params });
        return runResult;
      }
    };

    const mockPlayer = {
      activePlayer: signal({ playerid: '00:04:20:aa:bb:cc', name: 'Boom' })
    };

    const mockToast = {
      show: (msg: string) => toasts.push(msg)
    };

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: PluginsStore, useValue: mockPlugins },
        { provide: PlayerStore, useValue: mockPlayer },
        { provide: ToastService, useValue: mockToast }
      ]
    });

    const fixture = TestBed.createComponent(PluginSettingsComponent);
    fixture.detectChanges();
    return { fixture, ran, toasts };
  }

  it('shows only standalone actions as buttons and excludes field-bound add/remove actions', () => {
    const { fixture } = setup();
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('.plugin-actions button')) as HTMLButtonElement[];
    expect(buttons.map(b => b.textContent?.trim())).toEqual([
      'Check status',
      'Update Soloist binary',
      'Pair with code'
    ]);
  });

  it('runs parameterless standalone actions directly and opens a dialog for parameterized actions', async () => {
    const { fixture, ran } = setup();
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('.plugin-actions button')) as HTMLButtonElement[];

    buttons[1].click();
    await fixture.whenStable();
    expect(ran.map(r => r.action.name)).toEqual(['updateSoloist']);
    expect(fixture.componentInstance.dialog()).toBeNull();

    buttons[2].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.dialog()?.action.name).toBe('pair');
  });

  it('shows an error toast when a standalone action fails', async () => {
    const { fixture, toasts } = setup({ ok: false, error: 'Script missing', fieldErrors: {} });
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('.plugin-actions button')) as HTMLButtonElement[];

    buttons[1].click();
    await fixture.whenStable();
    expect(toasts).toEqual(['Script missing']);
  });
});
