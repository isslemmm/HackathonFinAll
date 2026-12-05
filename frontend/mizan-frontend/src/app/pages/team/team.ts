import { Component, PLATFORM_ID, inject, signal } from '@angular/core';
import { DatePipe, isPlatformBrowser } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { ApiService, errorMessage } from '../../core/api.service';
import { CurrentBusinessService } from '../../core/business/current-business.service';
import { Invitation, InvitableRole, Member } from '../../core/api/models';
import { TeamService } from '../../core/team/team.service';
import { LABELS } from '../../core/util/labels';

@Component({ selector: 'app-team', standalone: true, imports: [FormsModule, DatePipe], templateUrl: './team.html', styleUrl: './team.css' })
export class TeamPage {
  private team = inject(TeamService);
  private business = inject(CurrentBusinessService);
  private browser = isPlatformBrowser(inject(PLATFORM_ID));
  members = signal<Member[]>([]); invitations = signal<Invitation[]>([]);
  loading = signal(true); error = signal(''); notice = signal(''); email = signal(''); role = signal<InvitableRole>('PARTNER');
  link = signal(''); copied = signal(false); removing = signal<number | null>(null);
  readonly labels = LABELS;
  readonly owner = () => this.business.role() === 'OWNER';

  constructor() { this.load(); }
  load() { this.loading.set(true); this.error.set(''); this.team.members().subscribe({ next: rows => { this.members.set(rows); if (!this.owner()) { this.invitations.set([]); this.loading.set(false); return; } this.team.invitations().subscribe({ next: rows2 => { this.invitations.set(rows2); this.loading.set(false); }, error: e => { this.error.set(errorMessage(e)); this.loading.set(false); } }); }, error: e => { this.error.set(errorMessage(e)); this.loading.set(false); } }); }
  invite() { this.notice.set(''); this.error.set(''); this.team.invite(this.email().trim(), this.role()).subscribe({ next: invitation => { this.email.set(''); this.link.set(this.browser && invitation.token ? `${window.location.origin}/invitation/${invitation.token}` : ''); this.load(); }, error: e => this.error.set(this.inviteError(e)) }); }
  private inviteError(e: unknown) { const err = e as HttpErrorResponse; if (err.status === 409) return 'Cette personne est déjà membre ou a déjà une invitation en cours.'; if (err.status === 422) return 'Renseigne une adresse e-mail et un rôle valides.'; if (err.status === 403) return 'Seul le propriétaire peut gérer les membres.'; return errorMessage(e); }
  async copy() { if (!this.browser || !this.link()) return; try { await navigator.clipboard.writeText(this.link()); this.copied.set(true); } catch { this.error.set('Copie impossible. Sélectionne le lien et copie-le manuellement.'); } }
  cancelInvitation(id: number) { this.team.cancelInvitation(id).subscribe({ next: () => this.load(), error: e => this.error.set(errorMessage(e)) }); }
  setRole(id: number, role: InvitableRole) { this.team.updateMember(id, role).subscribe({ next: member => this.members.update(rows => rows.map(m => m.id === id ? member : m)), error: e => this.error.set(errorMessage(e)) }); }
  remove(id: number) { if (this.removing() !== id) { this.removing.set(id); return; } this.team.removeMember(id).subscribe({ next: () => { this.removing.set(null); this.load(); }, error: e => this.error.set(e instanceof HttpErrorResponse && e.status === 403 ? 'Seul le propriétaire peut retirer un membre.' : errorMessage(e)) }); }
}
