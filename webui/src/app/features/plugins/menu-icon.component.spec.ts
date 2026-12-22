import { TestBed } from '@angular/core/testing';
import { MenuEntry } from '../../core/models/lms.models';
import { MenuIconComponent } from './menu-icon.component';

const station = (image: string): MenuEntry => ({ id: '0.0', name: 'Station', type: 'audio', image, isaudio: true, hasitems: false });

describe('MenuIconComponent', () => {
  it('a picture that cannot be loaded shows the symbol; another entry in its place shows its own picture', () => {
    const fixture = TestBed.createComponent(MenuIconComponent);
    fixture.componentRef.setInput('entry', station('http://logo/fm4.png'));
    fixture.detectChanges();
    const page = fixture.nativeElement as HTMLElement;
    page.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(page.querySelector('img')).toBeNull();

    fixture.componentRef.setInput('entry', station('http://logo/oe1.png'));
    fixture.detectChanges();
    expect(page.querySelector('img')?.getAttribute('src')).toBe('http://logo/oe1.png');
  });
});
