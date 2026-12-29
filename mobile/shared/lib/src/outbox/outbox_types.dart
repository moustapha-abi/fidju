import '../api/api_client.dart';
import '../api/api_operation.dart';
import '../api/api_problem.dart';

/// Résultat d'une action mise en file.
sealed class EnqueueResult {
  const EnqueueResult();
}

/// Envoyée et acceptée (2xx, `Idempotent-Replayed` compris).
class Sent extends EnqueueResult {
  const Sent(this.response);
  final ApiResponse response;
}

/// Refusée définitivement par le cœur (4xx) : supprimée de la file.
class Rejected extends EnqueueResult {
  const Rejected(this.problem);
  final ApiProblem problem;
}

/// Gardée dans la file : coupure, panne du serveur, attente, ou action qui en
/// suit une autre. Aussi : action gardée à l'écart après un refus `403
/// ACCOUNT_DISABLED`, `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` du cœur, qui repart à la reconnexion de
/// son auteur dans la limite de l'âge maximal. Ni refus définitif ni envoi : aucun
/// résultat n'est publié sur `OutboxRepository.outcomes` tant qu'elle n'est pas
/// partie ou purgée.
class Queued extends EnqueueResult {
  const Queued({this.idempotencyKey});

  /// Clé de l'action gardée : permet de reconnaître son résultat sur
  /// `OutboxRepository.outcomes`. `null` seulement pour une valeur de test.
  final String? idempotencyKey;
}

/// Résultat définitif d'une action, publié sur le flux de la file.
class OutboxOutcome {
  const OutboxOutcome(this.idempotencyKey, this.result);

  final String idempotencyKey;

  /// [Sent] ou [Rejected] seulement.
  final EnqueueResult result;
}

/// Identifiant de l'utilisateur dont la session est ouverte, fourni par la
/// session (mission 5). Une action n'est envoyée que sous le jeton de son auteur.
abstract interface class CurrentUserSource {
  /// Identifiant opaque de l'utilisateur courant, ou `null` sans session.
  Future<String?> currentUserId();

  /// Exécute [send] sous la session de [userId] seulement : si le compte a
  /// changé (avant l'appel ou pendant l'acquisition du jeton), lève
  /// [OutboxUserChanged] sans que rien ne parte. Le jeton d'un autre compte
  /// n'est jamais joint à une action de [userId] (ADR 0014, point 7).
  Future<T> runAs<T>(String userId, Future<T> Function() send);

  /// Repère opaque de la session courante, relevé sans attente juste avant
  /// [runAs] (même instant que l'époque que [runAs] retient).
  Object? currentSessionMark();

  /// Dit si un refus d'accès (`403 ACCOUNT_DISABLED`, `TABLET_REVOKED`,
  /// `TABLET_IDENTITY_REQUIRED`) reçu pour [userId] sous la session [mark] vise
  /// encore l'état de la file. Faux seulement si une nouvelle session de
  /// [userId] est ouverte depuis : le refus visait l'ancienne session, ses
  /// actions ne sont ni isolées ni supprimées. Vrai si la session est encore la
  /// même, si elle est terminée sans reconnexion (cas normal : le refus l'a
  /// terminée) ou si un autre compte est connecté.
  bool refusalStillApplies(String userId, Object? mark);
}

/// Le compte a changé pendant l'envoi d'une action : elle reste en file, sans
/// tentative comptée. Ne porte aucune donnée.
class OutboxUserChanged implements Exception {
  const OutboxUserChanged();

  @override
  String toString() => 'OutboxUserChanged';
}

/// État du réseau, pour relancer l'envoi au retour de la connexion.
abstract interface class NetworkStatus {
  Future<bool> get isOnline;

  /// Émet `true` au retour d'un réseau, `false` à sa perte.
  Stream<bool> get onlineChanges;
}

/// Paramètres de la file. Aucune valeur de production n'est fixée ici : l'app
/// les fournit. Seul l'âge maximal a la valeur de l'ADR 0014 (72 heures).
class OutboxConfig {
  const OutboxConfig({
    this.maxAge = const Duration(hours: 72),
    required this.baseBackoff,
    required this.maxBackoff,
    required this.defaultRetryAfter,
    required this.cycleInterval,
    this.independentOperations = const <ApiOperation>[],
    this.countExpiredHeldActions = false,
    this.finalOnRateLimit = const <ApiOperation>[],
  });

  /// Âge maximal d'une action : au-delà, purgée sans renvoi (ADR 0014, arbitrage 1).
  final Duration maxAge;

  /// Attente avant le deuxième essai ; doublée à chaque échec.
  final Duration baseBackoff;

  /// Plafond de l'attente croissante.
  final Duration maxBackoff;

  /// Attente quand le cœur répond 409 ou 429 sans `Retry-After`.
  final Duration defaultRetryAfter;

  /// Intervalle entre deux cycles de la file lancés par `OutboxRunner`.
  final Duration cycleInterval;

  /// Opérations que l'app déclare indépendantes des autres actions (par exemple l'alerte de
  /// sécurité, que le cœur accepte sans rien d'autre en amont). Vide par défaut : ordre strict.
  /// Une action de ces opérations n'attend pas les actions créées avant elle, mais les actions
  /// créées après elle l'attendent (ordre strict : une fin de course ne double jamais une alerte
  /// en échec). Même méthode, même chemin exact. Ni sa clé, ni son compte, ni son âge maximal, ni
  /// ses règles d'erreur ne changent.
  final List<ApiOperation> independentOperations;

  /// Vrai pour tenir les totaux des actions gardées supprimées à l'âge maximal, que le
  /// téléphone du tricycle signale au cœur (`reportHeldDriverActions`, ADR 0092). Faux par
  /// défaut : rien n'est compté.
  final bool countExpiredHeldActions;

  /// Opérations dont un `429` est un refus définitif : l'action est supprimée et [Rejected] est
  /// publié, sans renvoi. Pour une limite que le renvoi ne lève pas (envoi du reçu par SMS).
  /// Même méthode et même chemin ; un paramètre du chemin (`{rideId}`) vaut pour toute valeur.
  /// Vide par défaut : un `429` est renvoyé après attente, avec la même clé.
  final List<ApiOperation> finalOnRateLimit;
}

/// Tentative d'enregistrer une route qui ne doit jamais être mise en file
/// (authentification, ADR 0014 point 4) ou une lecture.
class OutboxRefusedException implements Exception {
  const OutboxRefusedException(this.reason);
  final String reason;

  @override
  String toString() => 'OutboxRefusedException($reason)';
}
