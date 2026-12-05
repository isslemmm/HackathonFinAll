import { Component, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { AuthService } from '../core/auth.service';
import { CurrentBusinessService } from '../core/business/current-business.service';
import { Action } from '../core/api/models';

@Component({
  selector: 'app-header',
  imports: [RouterLink, RouterLinkActive],
  templateUrl: './header.html',
  styleUrl: './header.css',
})
export class Header {
  auth = inject(AuthService);
  business = inject(CurrentBusinessService);
  open = signal(false);
  constructor() { if (this.auth.isLoggedIn()) this.business.load().subscribe(); }
  can(action: Action) { return this.business.can(action); }
  toggle() { this.open.update(v => !v); }
  close() { this.open.set(false); }
  logout() { this.close(); this.auth.logout(); }
}
