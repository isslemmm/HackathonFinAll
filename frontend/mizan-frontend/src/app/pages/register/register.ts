import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth.service';
import { errorMessage } from '../../core/api.service';

@Component({ selector: 'app-register', imports: [ReactiveFormsModule, RouterLink], templateUrl: './register.html', styleUrl: '../auth.css' })
export class Register {
  private fb = inject(FormBuilder);
  private auth = inject(AuthService);
  private router = inject(Router);

  form = this.fb.nonNullable.group({
    fullName: ['', [Validators.required, Validators.maxLength(120)]],
    businessName: ['', [Validators.required, Validators.maxLength(120)]],
    activityType: ['', [Validators.required, Validators.maxLength(60)]],
    governorate: ['', [Validators.required, Validators.maxLength(60)]],
    delegation: ['', Validators.maxLength(60)],
    activityStartYear: [new Date().getFullYear(), [Validators.required, Validators.min(1900), Validators.max(2100)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(255)]],
    password: ['', [Validators.required, Validators.minLength(6), Validators.maxLength(72)]],
  });
  loading = signal(false);
  error = signal('');

  invalid(name: keyof typeof this.form.controls) { const c = this.form.controls[name]; return c.touched && c.invalid; }

  submit() {
    if (this.loading()) return;
    if (this.form.invalid) { this.form.markAllAsTouched(); return; }
    this.loading.set(true); this.error.set('');
    const v = this.form.getRawValue();
    this.auth.register({
      ...v, fullName: v.fullName.trim(), businessName: v.businessName.trim(),
      activityType: v.activityType.trim(), governorate: v.governorate.trim(),
      delegation: v.delegation.trim(), email: v.email.trim(),
    }).subscribe({
      next: () => this.router.navigate(['/dashboard'], { queryParams: { bienvenue: '1' } }),
      error: e => { this.error.set(errorMessage(e, "Inscription impossible. Vérifie les informations saisies.")); this.loading.set(false); },
    });
  }
}
