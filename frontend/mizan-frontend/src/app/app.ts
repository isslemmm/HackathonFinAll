
import { Component, inject, signal } from '@angular/core';
import { Router, RouterOutlet, NavigationEnd } from '@angular/router';
import { filter } from 'rxjs';
import { Header } from './shared/header';

@Component({
  imports: [RouterOutlet, Header],
  selector: 'app-root',
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  private router = inject(Router);

  showHeader = signal(this.shouldShowHeader(this.router.url));

  constructor() {
    this.router.events
      .pipe(
        filter((event): event is NavigationEnd => event instanceof NavigationEnd)
      )
      .subscribe(event => {
        this.showHeader.set(
          this.shouldShowHeader(event.urlAfterRedirects)
        );
      });
  }

  private shouldShowHeader(url: string): boolean {
    const path = url.split('?')[0].split('#')[0];

    return path !== '/connexion' && path !== '/inscription';
  }
}
