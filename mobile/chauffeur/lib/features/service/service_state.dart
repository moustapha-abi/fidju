import 'shift_models.dart';

/// Écran affiché par le parcours d'ouverture du service.
enum ServicePhase {
  /// Lecture du service, du véhicule et du dernier relevé.
  loading,

  /// La lecture a échoué ou le cœur l'a refusée : rien n'est affirmé.
  loadFailed,

  /// Accueil « Hors service » avec l'action d'ouvrir son service.
  offDuty,

  /// Contrôle avant service (ADR 0060, point 1).
  checklist,

  /// Saisie du kilométrage de début.
  odometer,

  /// Avertissement d'un relevé supérieur de plus de 300 km au dernier (ADR 0060, point 2).
  odometerWarning,

  /// Envoi de l'ouverture au cœur.
  sending,

  /// Ouverture enregistrée sur le téléphone, pas encore acceptée par le cœur.
  queued,

  /// L'ouverture enregistrée sur le téléphone a quitté la file sans être envoyée
  /// (gardée trop longtemps hors réseau) et le cœur n'a pas de service ouvert.
  expired,

  /// État inconnu : la réponse est illisible ou une erreur interne est survenue,
  /// l'ouverture a pu partir. Seule « Actualiser » (relecture du service) tranche.
  uncertain,

  /// Le cœur a refusé l'ouverture (hors relevé trop bas, montré sur la saisie).
  refused,

  /// Service ouvert, chauffeur « Disponible ».
  available,
}

/// Résultat d'un essai de solde d'un service fermé ailleurs (`ServiceController`).
enum SettleOutcome {
  /// Soldé (récapitulatif et fin de session lancés) ou sans objet : rien à garder.
  done,

  /// Une course, son paiement ou son refus est à l'écran : l'essai attend qu'elle parte.
  waitingRide,

  /// Une action attend dans la file : elle part d'abord, la fin de session la supprimerait.
  waitingQueue,

  /// Une fermeture est en cours ou en file sur ce téléphone : elle a son propre chemin.
  waitingClose,

  /// Le récapitulatif n'a pas pu être lu : rien n'est affirmé, le service reste à solder.
  unreadable,
}

/// Résultat de l'appui sur « Prendre mon service » (`ServiceController.requestStart`).
enum StartOutcome {
  /// Le contrôle avant service est ouvert, ou le geste est pris en charge à l'écran.
  handled,

  /// Un service fermé ailleurs attend l'envoi d'une action : l'écran « En attente d'envoi » s'ouvre.
  showQueue,
}

/// Points du contrôle avant service. La liste est à valider par le titulaire
/// (ADR 0060, question ouverte) : ne rien ajouter ni retirer sans sa décision.
enum ChecklistPoint { tiresAndBrakes, lightsAndHorn, cleanCabin, phoneMountedAndPowered }

/// Au-delà de cet écart avec le dernier relevé, le téléphone avertit (ADR 0060,
/// point 2, valeur de départ). Le relevé n'est jamais refusé pour cette raison.
const int odometerWarningThresholdKm = 300;

/// Nombre maximal de chiffres saisis au pavé : au-delà, aucun relevé réel.
const int odometerMaxDigits = 7;

/// État du parcours d'ouverture du service.
class ServiceState {
  const ServiceState({
    this.phase = ServicePhase.loading,
    this.context = const ServiceContext(),
    this.contextUnavailable = false,
    this.checked = const <ChecklistPoint>{},
    this.odometerDigits = '',
    this.failure,
    this.traceId,
    this.shift,
    this.shiftClosed = false,
  });

  final ServicePhase phase;

  /// Véhicule et dernier relevé lus au démarrage.
  final ServiceContext context;

  /// Vrai si la lecture du démarrage n'a pas pu se faire faute de réseau : le
  /// véhicule et le dernier relevé sont alors inconnus.
  final bool contextUnavailable;

  /// Points touchés par le chauffeur, jamais cochés par le téléphone.
  final Set<ChecklistPoint> checked;

  /// Chiffres saisis, sans espace.
  final String odometerDigits;

  /// Raison du dernier refus ou échec à afficher.
  final ServiceFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Service ouvert, une fois accepté par le cœur.
  final Shift? shift;

  /// Le cœur a dit, par une lecture réussie, que [shift] n'est plus ouvert (fermé ailleurs), mais une
  /// course ou une action en file garde encore l'écran : la mesure des positions est déjà arrêtée,
  /// l'accueil « Hors service » et la fin de session suivent dès que la course est close et la file vide.
  /// Retombe à faux dès qu'un autre service est donné ou que le service est effacé.
  final bool shiftClosed;

  /// Vrai quand le chauffeur a touché chacun des points.
  bool get allChecked => checked.length == ChecklistPoint.values.length;

  /// Relevé saisi, `null` si rien n'est saisi.
  int? get odometerKm => odometerDigits.isEmpty ? null : int.tryParse(odometerDigits);

  /// Écart avec le dernier relevé, `null` si l'un des deux est inconnu.
  int? get odometerGapKm {
    final int? last = context.tablet.lastOdometerKm;
    final int? entered = odometerKm;
    return last == null || entered == null ? null : entered - last;
  }

  /// Vrai si le relevé saisi dépasse de plus de 300 km le dernier relevé.
  bool get odometerIsHigh => (odometerGapKm ?? 0) > odometerWarningThresholdKm;

  ServiceState copyWith({
    ServicePhase? phase,
    ServiceContext? context,
    bool? contextUnavailable,
    Set<ChecklistPoint>? checked,
    String? odometerDigits,
    ServiceFailure? failure,
    bool clearFailure = false,
    String? traceId,
    Shift? shift,
    bool clearShift = false,
    bool? shiftClosed,
  }) => ServiceState(
    phase: phase ?? this.phase,
    context: context ?? this.context,
    contextUnavailable: contextUnavailable ?? this.contextUnavailable,
    checked: checked ?? this.checked,
    odometerDigits: odometerDigits ?? this.odometerDigits,
    failure: clearFailure ? null : failure ?? this.failure,
    traceId: clearFailure ? null : traceId ?? this.traceId,
    // Une lecture qui ne trouve aucun service ouvert l'efface : le suivi des positions
    // lit ce service (ADR 0065), il ne doit pas survivre à sa clôture.
    shift: clearShift ? null : shift ?? this.shift,
    shiftClosed: clearShift || shift != null ? false : shiftClosed ?? this.shiftClosed,
  );
}
