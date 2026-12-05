import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { TeamService } from '../../core/team/team.service';
import { InvitationPreview } from '../../core/api/models';
import { LABELS } from '../../core/util/labels';
import { HttpErrorResponse } from '@angular/common/http';
import { CurrentBusinessService } from '../../core/business/current-business.service';
import { AuthService } from '../../core/auth.service';
import { errorMessage } from '../../core/api.service';

@Component({ selector: 'app-invitation', standalone: true, templateUrl: './invitation.html' })
export class InvitationPage {
  private route = inject(ActivatedRoute); private router = inject(Router); private api = inject(TeamService);
  private business = inject(CurrentBusinessService); private auth = inject(AuthService);
  preview = signal<InvitationPreview | null>(null); loading = signal(true); busy = signal(false); error = signal('');
  readonly labels = LABELS; private token = '';
  constructor() {
    this.token = this.route.snapshot.paramMap.get('jeton') ?? '';
    this.api.preview(this.token).subscribe({ next: p => { this.preview.set(p); this.loading.set(false); }, error: e => { this.error.set(e instanceof HttpErrorResponse && e.status === 404 ? LABELS.errors.invitationMissing : errorMessage(e)); this.loading.set(false); } });
  }
  accept() { this.busy.set(true); this.error.set(''); this.api.accept(this.token).subscribe({ next: () => this.business.load(true).subscribe({ next: () => this.router.navigateByUrl('/app/saisie'), error: e => { this.error.set(errorMessage(e)); this.busy.set(false); } }), error: e => { this.error.set(e instanceof HttpErrorResponse && e.status === 409 ? LABELS.errors.alreadyInBusiness : errorMessage(e)); this.busy.set(false); } }); }
  decline() { this.busy.set(true); this.api.decline(this.token).subscribe({ next: () => { this.auth.logout(); this.router.navigateByUrl('/'); }, error: e => { this.error.set(errorMessage(e)); this.busy.set(false); } }); }
}
