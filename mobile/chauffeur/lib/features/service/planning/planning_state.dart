import 'planning_models.dart';

/// Ce que le téléphone sait du planning, pour la session en cours.
///
/// [shifts] est la dernière version reçue (`null` : rien n'a été reçu), [receivedAt]
/// l'instant de sa réception. Elle n'est gardée qu'en mémoire : aucun planning n'est
/// écrit sur le téléphone (la base locale chiffrée n'est pas encore là).
class PlanningState {
  const PlanningState({
    this.loading = false,
    this.failed = false,
    this.offline = false,
    this.shifts,
    this.receivedAt,
  });

  /// Une lecture est en cours.
  final bool loading;

  /// La dernière lecture a échoué (coupure, refus, réponse illisible) : [shifts], s'il y
  /// en a, est une version plus ancienne.
  final bool failed;

  /// Le réseau a été perdu et aucune lecture n'a abouti depuis : [shifts] a pu changer.
  final bool offline;

  /// Dernière version reçue, `null` si aucune lecture n'a abouti.
  final List<PlannedShift>? shifts;

  /// Instant de réception de [shifts].
  final DateTime? receivedAt;

  /// Vrai si une version a été reçue (même vide).
  bool get hasVersion => shifts != null && receivedAt != null;

  /// Version gardée à présenter avec sa date : lecture échouée ou réseau perdu depuis.
  bool get stale => hasVersion && (failed || offline);

  PlanningState copyWith({bool? loading, bool? failed, bool? offline}) => PlanningState(
    loading: loading ?? this.loading,
    failed: failed ?? this.failed,
    offline: offline ?? this.offline,
    shifts: shifts,
    receivedAt: receivedAt,
  );
}
