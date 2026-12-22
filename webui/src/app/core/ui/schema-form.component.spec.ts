import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SchemaField } from '../models/settings-schema';
import { FieldChange, SchemaFormComponent } from './schema-form.component';

/** The form drawn from the server's description: durations in their unit, what no value means */
describe('SchemaFormComponent', () => {
  const timeout: SchemaField = { key: 'timeout', type: 'duration', unit: 'minutes', min: 1, optional: 1, none: 'never',
    label: 'Stop after' };

  function form(fields: SchemaField[], values: Record<string, unknown>) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(SchemaFormComponent);
    fixture.componentRef.setInput('fields', fields);
    fixture.componentRef.setInput('values', values);
    fixture.detectChanges();
    return fixture;
  }

  it('a duration in minutes: shown and sent in its unit, the value stays a duration; empty is none', () => {
    const fixture = form([timeout], { timeout: 'PT1H30M' });
    const component = fixture.componentInstance;
    const sent: FieldChange[] = [];
    component.save.subscribe(change => sent.push(change));

    expect(component.amount(timeout)).toBe('90');
    const input = fixture.nativeElement.querySelector('input[type="number"]') as HTMLInputElement;
    expect(input.placeholder).toBe('never');
    component.sendAmount(timeout, '10');
    component.sendAmount(timeout, ' ');
    expect(sent.map(change => change.value)).toEqual(['PT600S', '']);
  });

  it('a duration without a unit is in seconds', () => {
    const delay: SchemaField = { key: 'delay', type: 'duration', label: 'Delay' };
    const component = form([delay], { delay: 'PT2.5S' }).componentInstance;

    expect(component.amount(delay)).toBe('2.5');
    expect(component.unitLabel(delay)).toBe('schema-form.seconds');
  });

  it('a whole number in short limits: a slider on a page, a number field in a strip', () => {
    const volume: SchemaField = { key: 'defaultVolume', type: 'integer', min: 0, max: 100, label: 'Default volume' };
    const fixture = form([volume], { defaultVolume: 50 });
    expect(fixture.componentInstance.kind(volume)).toBe('slider');

    fixture.componentRef.setInput('compact', true);
    fixture.detectChanges();
    expect(fixture.componentInstance.kind(volume)).toBe('number');
    expect((fixture.nativeElement.querySelector('input') as HTMLInputElement).type).toBe('number');
  });

  it('a choice: "none" is named by the server where it says what it means', () => {
    const analogOut: SchemaField = { key: 'analogOut', type: 'choice', optional: 1, none: 'Not set',
      options: [{ value: 'HEADPHONES', label: 'Headphones' }] };
    const component = form([analogOut], { analogOut: null }).componentInstance;

    expect(component.options(analogOut)[0]).toEqual({ value: '', label: 'Not set' });
  });

  it('a duration in days is labelled in days', () => {
    const keep: SchemaField = { key: 'keep', type: 'duration', unit: 'days', label: 'Keep' };
    const component = form([keep], { keep: 'PT48H' }).componentInstance;

    expect(component.amount(keep)).toBe('2');
    expect(component.unitLabel(keep)).toBe('schema-form.days');
  });

  it('a record within gets what the form got: the choices of its owner, the strip', () => {
    const account: SchemaField = { key: 'account', type: 'record', label: 'Account', fields: [
      { key: 'user', type: 'choice', choicesFrom: 'accounts.username', label: 'User' },
      { key: 'volume', type: 'integer', min: 0, max: 100, label: 'Volume' }] };
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(SchemaFormComponent);
    fixture.componentRef.setInput('fields', [account]);
    fixture.componentRef.setInput('values', { account: { user: 'anna', volume: 50 } });
    fixture.componentRef.setInput('choices', () => ['anna', 'bert']);
    fixture.componentRef.setInput('compact', true);
    fixture.detectChanges();

    const page = fixture.nativeElement as HTMLElement;
    expect([...page.querySelectorAll('option')].map(o => o.value)).toEqual(['anna', 'bert']);
    expect(page.querySelector('input[type="range"]')).toBeNull();
  });

  it('a secret with actions shows set/not-set and emits add and remove requests', () => {
    const apiKey: SchemaField = { key: 'apiKey', type: 'secret', label: 'API Key', readonly: 1,
      add: 'setApiKey', remove: 'clearApiKey' };
    const fixture = form([apiKey], { apiKey: { set: 1 } });
    const actions: { action: string; direct: boolean }[] = [];
    fixture.componentInstance.requestAction.subscribe(req => actions.push({ action: req.action, direct: req.direct }));

    const page = fixture.nativeElement as HTMLElement;
    const addBtn = page.querySelector('button.btn-secondary-sm') as HTMLButtonElement;
    const removeBtn = page.querySelector('button.chip-del') as HTMLButtonElement;
    expect(addBtn?.textContent?.trim()).toBe('schema-form.andern');
    expect(removeBtn).not.toBeNull();
    addBtn.click();
    removeBtn.click();
    expect(actions).toEqual([
      { action: 'setApiKey', direct: false },
      { action: 'clearApiKey', direct: true }
    ]);

    fixture.componentRef.setInput('values', { apiKey: { set: 0 } });
    fixture.detectChanges();
    expect((page.querySelector('button.btn-secondary-sm') as HTMLButtonElement)?.textContent?.trim())
      .toBe('schema-form.setzen');
    expect(page.querySelector('button.chip-del')).toBeNull();
  });
});
