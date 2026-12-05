import { Pipe, PipeTransform } from '@angular/core';
import { formatTnd } from '../core/money';

@Pipe({ name: 'tnd' })
export class TndPipe implements PipeTransform {
  transform(millimes: number | null | undefined, withSign = false): string {
    return formatTnd(millimes, withSign);
  }
}
