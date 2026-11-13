import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, ParamMap } from '@angular/router';
import { map } from 'rxjs';

import { RidesView, UNPAID_VIEW_PARAM } from './rides-tabs';
import { Rides } from './rides';
import { UnpaidRides } from './unpaid-rides/unpaid-rides';

function viewOf(params: ParamMap): RidesView {
  return params.get('vue') === UNPAID_VIEW_PARAM ? 'unpaid' : 'all';
}

/**
 * Page « Courses » : vue « Toutes les courses » (`Rides`) ou vue « Non payées » (`UnpaidRides`,
 * L1-PAY-02), selon le paramètre d'URL `vue`. Une seule vue existe à la fois : celle qu'on quitte
 * est détruite, avec ses minuteurs et ses abonnements.
 */
@Component({
  selector: 'fj-rides-page',
  imports: [Rides, UnpaidRides],
  template: `
    @if (view() === 'unpaid') {
      <fj-unpaid-rides />
    } @else {
      <fj-rides />
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RidesPage {
  private readonly route = inject(ActivatedRoute);

  protected readonly view = toSignal(this.route.queryParamMap.pipe(map(viewOf)), {
    initialValue: viewOf(this.route.snapshot.queryParamMap),
  });
}
