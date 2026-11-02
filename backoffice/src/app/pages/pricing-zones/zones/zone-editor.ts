import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable } from 'rxjs';

import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { ZoneApi } from '../../../api/zone-api.service';
import {
  GeoJsonPolygon,
  Position,
  Zone,
  ZoneCreate,
  ZONE_NAME_MAX_LENGTH,
  ZONE_TYPES,
  ZoneType,
  ZoneUpdate,
} from '../../../api/zone.models';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { FieldMessage } from '../../../shared/field-message';
import { trimmed } from '../../../shared/form-helpers';
import { MIN_VERTICES, PolygonEditor } from './polygon-draft';

/** Échec après lequel le serveur a pu enregistrer la zone (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/** Demande à la carte : poser un sommet au centre, ou y placer le sommet choisi. */
export type CenterRequest = 'add' | 'move';

/** Annonce du volet (zone `aria-live`) : clé de `fr.json` et paramètres. */
interface Announcement {
  readonly key: string;
  readonly params?: Record<string, unknown>;
}

/**
 * Volet de création ou de modification d'une zone (`createZone`, `updateZone` ; FLEET_MANAGER et
 * ADMIN), à côté de la carte et non modal : la carte reste utilisable pendant le tracé. Le
 * polygone se trace sur la carte (clic, glisser) ou au clavier depuis la liste des sommets.
 * Une clé `Idempotency-Key` par volet ouvert : la même à chaque renvoi du même contenu.
 */
@Component({
  selector: 'fj-zone-editor',
  imports: [ReactiveFormsModule, TranslatePipe, FieldMessage, ErrorAlert, BusyButton],
  templateUrl: './zone-editor.html',
  styleUrl: './zone-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ZoneEditor implements OnInit {
  /** Zone modifiée, ou `null` pour une nouvelle zone. */
  readonly zone = input<Zone | null>(null);
  /** Tracé partagé avec la carte. */
  readonly polygon = input.required<PolygonEditor>();

  readonly saved = output<Zone>();
  readonly cancelled = output<void>();
  readonly centerRequested = output<CenterRequest>();
  /** Sommet choisi dans la liste : la carte se centre sur lui. */
  readonly vertexFocused = output<Position>();
  readonly busy = output<boolean>();
  /** Échec d'issue inconnue : la liste des zones est relue à la fermeture. */
  readonly uncertain = output<void>();

  private readonly api = inject(ZoneApi);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();

  protected readonly types = ZONE_TYPES;
  protected readonly maxLength = ZONE_NAME_MAX_LENGTH;
  protected readonly minVertices = MIN_VERTICES;
  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.maxLength(ZONE_NAME_MAX_LENGTH), trimmed]],
    // Aucun type par défaut : le gestionnaire le choisit.
    type: ['' as ZoneType | '', [Validators.required]],
  });

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Le tracé a été soumis avec un défaut : le défaut s'affiche en erreur. */
  protected readonly submitted = signal(false);
  protected readonly nameRefused = signal(false);
  protected readonly geometryRefused = signal(false);
  protected readonly confirmingCancel = signal(false);
  protected readonly announcement = signal<Announcement | null>(null);

  protected readonly draft = computed(() => this.polygon().draft());
  protected readonly issue = computed(() => this.polygon().issues()[0] ?? null);

  private readonly nameInput = viewChild<ElementRef<HTMLInputElement>>('nameInput');
  private readonly typeGroup = viewChild<ElementRef<HTMLElement>>('typeGroup');
  private readonly vertexHeading = viewChild<ElementRef<HTMLElement>>('vertexHeading');
  private readonly cancelConfirm = viewChild<ElementRef<HTMLElement>>('cancelConfirm');
  private readonly errorAlert = viewChild<ErrorAlert, ElementRef<HTMLElement>>(ErrorAlert, {
    read: ElementRef,
  });

  constructor() {
    this.form.controls.name.valueChanges.subscribe(() => this.nameRefused.set(false));
    this.focus(this.nameInput);
  }

  ngOnInit(): void {
    const zone = this.zone();
    if (zone) {
      this.form.setValue({ name: zone.name, type: zone.type });
      this.form.controls.type.disable();
    }
  }

  protected isEdit(): boolean {
    return this.zone() !== null;
  }

  /** Clic sur la carte : relayé par l'écran. */
  vertexAdded(): void {
    this.geometryRefused.set(false);
    this.announce('zones.editor.announce.added', { index: (this.draft().selected ?? 0) + 1 });
  }

  /** Sommet déplacé sur la carte : relayé par l'écran. */
  vertexMoved(index: number): void {
    this.geometryRefused.set(false);
    this.announce('zones.editor.announce.moved', { index: index + 1 });
  }

  protected selectVertex(index: number): void {
    const polygon = this.polygon();
    polygon.select(index);
    this.vertexFocused.emit(polygon.draft().vertices[index]);
  }

  protected removeVertex(index: number): void {
    this.polygon().remove(index);
    this.geometryRefused.set(false);
    this.announce('zones.editor.announce.removed', { index: index + 1 });
    // Le bouton retiré disparaît : le focus revient au titre de la liste.
    this.focus(this.vertexHeading);
  }

  protected undo(): void {
    this.polygon().undo();
    this.geometryRefused.set(false);
    this.announce('zones.editor.announce.undone');
  }

  protected requestCenter(request: CenterRequest): void {
    this.centerRequested.emit(request);
  }

  /** Coordonnée affichée : 6 décimales, virgule, signe moins typographique (U+2212). */
  protected formatCoordinate(value: number): string {
    return value
      .toLocaleString('fr-FR', { minimumFractionDigits: 6, maximumFractionDigits: 6 })
      .replace(/^-/, '\u2212');
  }

  protected cancel(): void {
    if (this.saving()) {
      return;
    }
    const dirty = this.polygon().changed() || this.form.dirty;
    if (!dirty) {
      this.cancelled.emit();
      return;
    }
    this.confirmingCancel.set(true);
    this.focus(this.cancelConfirm);
  }

  protected keepEditing(): void {
    this.confirmingCancel.set(false);
  }

  protected discard(): void {
    this.cancelled.emit();
  }

  protected save(): void {
    if (this.saving()) {
      return;
    }
    this.error.set(null);
    this.submitted.set(true);
    const geometry = this.polygon().polygon();
    const { name, type } = this.form.getRawValue();
    if (this.form.invalid || geometry === null) {
      this.form.markAllAsTouched();
      if (this.form.controls.name.invalid) {
        this.focus(this.nameInput);
      } else if (this.form.controls.type.invalid) {
        this.focus(this.typeGroup);
      } else {
        this.focus(this.vertexHeading);
      }
      return;
    }
    this.send(name.trim(), type as ZoneType, geometry);
  }

  private send(name: string, type: ZoneType, geometry: GeoJsonPolygon): void {
    const zone = this.zone();
    let request: Observable<Zone>;
    if (zone) {
      const body: ZoneUpdate = { name, geometry };
      request = this.api.updateZone(zone.id, body, this.key.for({ zoneId: zone.id, ...body }));
    } else {
      const body: ZoneCreate = { name, type, geometry };
      request = this.api.createZone(body, this.key.for(body));
    }
    this.saving.set(true);
    this.busy.emit(true);
    // Même texte que le bouton occupé : un seul libellé pour cet état (anomalie #128).
    this.announce('common.saving');
    request.subscribe({
      next: (result) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(result);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    this.busy.emit(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    // Les messages reçus ne sont jamais affichés tels quels : seul le champ concerné est signalé.
    const onName = error.fieldErrors.some((fieldError) => fieldError.field === 'name');
    const onGeometry =
      error.code === 'ZONE_GEOMETRY_INVALID' ||
      error.fieldErrors.some((fieldError) => fieldError.field.startsWith('geometry'));
    this.nameRefused.set(onName);
    this.geometryRefused.set(onGeometry);
    this.error.set({ ...error, fieldErrors: [] });
    // Le message d'erreur reçoit le focus (`tabindex="-1"` de `fj-error-alert`, sans
    // `role="alert"` grâce à `focusTarget`) et porte seul l'annonce du refus : la zone
    // d'annonce est vidée (anomalie #128).
    this.announcement.set(null);
    afterNextRender(
      () =>
        this.errorAlert()
          ?.nativeElement.querySelector<HTMLElement>('[data-fj-error-alert]')
          ?.focus(),
      { injector: this.injector },
    );
  }

  private announce(key: string, params?: Record<string, unknown>): void {
    this.announcement.set({ key, params });
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined): void {
    afterNextRender(() => target()?.nativeElement.focus(), { injector: this.injector });
  }
}
