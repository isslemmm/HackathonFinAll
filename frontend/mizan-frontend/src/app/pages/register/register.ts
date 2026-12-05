
import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';

import { AuthService } from '../../core/auth.service';
import { errorMessage } from '../../core/api.service';

@Component({
  selector: 'app-register',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './register.html',
  styleUrl: '../auth.css'
})
export class Register {
  private fb = inject(FormBuilder);
  private auth = inject(AuthService);
  private router = inject(Router);
  private route = inject(ActivatedRoute);

  invited = this.route.snapshot.queryParamMap
    .get('retour')?.startsWith('/invitation/') ?? false;

  returnParams = {
    retour: this.route.snapshot.queryParamMap.get('retour')
  };

  form = this.fb.nonNullable.group({
    fullName: ['', [Validators.required, Validators.minLength(2)]],
    businessName: ['', Validators.required],
    activityType: ['', Validators.required],
    governorate: ['', Validators.required],
    delegation: [''],
    activityStartYear: [
      new Date().getFullYear(),
      [Validators.required, Validators.min(1900), Validators.max(2100)]
    ],
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(6)]],
  });

  loading = signal(false);
  error = signal('');

  invalid(name: keyof typeof this.form.controls) {
    const c = this.form.controls[name];
    return c.touched && c.invalid;
  }

  submit() {
    if (this.invited) {
      const invitedControls = [
        this.form.controls.fullName,
        this.form.controls.email,
        this.form.controls.password
      ];

      invitedControls.forEach(control => control.markAsTouched());

      if (invitedControls.some(control => control.invalid)) return;
    } else if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }

    this.loading.set(true);
    this.error.set('');

    const v = this.form.getRawValue();

    const creation: Observable<unknown> = this.invited
      ? this.auth.registerInvited({
          fullName: v.fullName,
          email: v.email,
          password: v.password
        })
      : this.auth.register(v);

    creation.subscribe({
      next: () => this.auth.login(v.email, v.password).subscribe({
        next: () => this.router.navigateByUrl(
          this.route.snapshot.queryParamMap.get('retour') || '/app/saisie'
        ),
        error: () => this.router.navigateByUrl('/connexion'),
      }),

      error: (e: unknown) => {
        this.error.set(
          errorMessage(
            e,
            "Inscription impossible. Cet email est peut-être déjà utilisé."
          )
        );
        this.loading.set(false);
      },
    });
  }
}
