import { Component, PLATFORM_ID, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { ApiService, errorMessage } from '../../core/api.service';

@Component({ selector: 'app-passport', standalone: true, templateUrl: './passport.html' })
export class PassportPage {
  private api = inject(ApiService);
  private browser = isPlatformBrowser(inject(PLATFORM_ID));
  loading = signal(false); error = signal('');

  download() {
    if (!this.browser) return;
    this.loading.set(true); this.error.set('');
    this.api.downloadPassport().subscribe({
      next: blob => { const url = URL.createObjectURL(blob); const anchor = document.createElement('a'); anchor.href = url; anchor.download = 'passeport-financier-mizan.pdf'; anchor.click(); URL.revokeObjectURL(url); this.loading.set(false); },
      error: e => { this.error.set(errorMessage(e, "Le passeport n'est pas disponible pour le moment.")); this.loading.set(false); },
    });
  }
}
