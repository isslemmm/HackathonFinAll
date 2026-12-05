import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Invitation, InvitationPreview, InvitableRole, Member } from '../api/models';

@Injectable({ providedIn: 'root' })
export class TeamService {
  private http = inject(HttpClient);
  members() { return this.http.get<Member[]>('/api/businesses/me/members'); }
  invitations() { return this.http.get<Invitation[]>('/api/businesses/me/invitations'); }
  invite(email: string, role: InvitableRole) { return this.http.post<Invitation>('/api/businesses/me/invitations', { email, role }); }
  cancelInvitation(id: number) { return this.http.delete<void>(`/api/businesses/me/invitations/${id}`); }
  updateMember(id: number, role: InvitableRole) { return this.http.patch<Member>(`/api/businesses/me/members/${id}`, { role }); }
  removeMember(id: number) { return this.http.delete<void>(`/api/businesses/me/members/${id}`); }
  preview(token: string) { return this.http.get<InvitationPreview>(`/api/invitations/${encodeURIComponent(token)}`); }
  accept(token: string) { return this.http.post<void>('/api/invitations/accept', { token }); }
  decline(token: string) { return this.http.post<void>('/api/invitations/decline', { token }); }
}
