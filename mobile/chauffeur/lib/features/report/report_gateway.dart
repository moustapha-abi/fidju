import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import '../ride/ride_gateway.dart' show rideFailureFromProblem;
import '../ride/ride_models.dart' show RideFailure;

/// Longueur maximale du signalement, en caractères Unicode (`ReportCreate.description`,
/// `maxLength` du contrat ; le cœur compte les points de code, `codePointCount`).
const int reportTextMaxLength = 2000;

/// Nombre de caractères de [text], compté comme le contrat et le cœur : un point de code
/// Unicode compte pour un (un émoji vaut 1, et non 2 unités UTF-16).
int reportLength(String text) => text.runes.length;

/// Texte prêt à être gardé : sans caractère nul (que le cœur refuse) et plafonné à
/// [reportTextMaxLength] caractères (le texte collé trop long est coupé). Compte comme le
/// contrat et le cœur : en points de code, jamais au milieu d'une paire de substitution.
String clampReportText(String text) {
  final String clean = text.contains('\u0000') ? text.replaceAll('\u0000', '') : text;
  if (reportLength(clean) <= reportTextMaxLength) return clean;
  return String.fromCharCodes(clean.runes.take(reportTextMaxLength));
}

/// Cause d'un refus définitif en ligne, ou d'une panne passagère, du signalement : le
/// texte vient du fichier de traduction.
enum ReportFailure {
  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// Autre refus définitif (validation `400`, code inconnu de cette version) : rien n'est
  /// affirmé sur la suite, la clé d'idempotence de l'essai est épuisée.
  refused,

  /// Panne passagère du cœur (5xx, 429) ou délai dépassé : renvoi possible avec la MÊME clé.
  serverBusy,

  /// Le cœur traite déjà une demande de même clé (`IDEMPOTENCY_REQUEST_IN_PROGRESS`).
  inProgress,

  /// Erreur interne ou réponse illisible : rien n'est affirmé.
  unexpected,

  /// Refus définitif reçu au RENVOI d'un envoi non confirmé : le premier envoi a pu être
  /// enregistré. Posé par le contrôleur, jamais par la passerelle.
  refusedUnconfirmed,
}

/// Refus du cœur rendu sur un écran « formulaire » (« Rien n'a été envoyé. »).
enum ReportDecline {
  /// `409 RIDE_NOT_FINISHED` : « Signalement impossible » (statut non admis).
  notReportable,

  /// `403` : « Signalement refusé » (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `404` : « Course introuvable » (course inconnue ou qui n'est pas celle du chauffeur).
  notFound,
}

/// Résultat d'un signalement.
sealed class ReportResult {
  const ReportResult();
}

/// Le cœur a enregistré le signalement : réponse `201` (neuve, ou mémorisée et rejouée).
final class ReportSaved extends ReportResult {
  const ReportSaved();
}

/// Refus du cœur à afficher en gabarit « formulaire » (409, 403, 404). Rien n'a été
/// enregistré ; la clé d'idempotence de cet essai est épuisée.
final class ReportDeclined extends ReportResult {
  const ReportDeclined(this.decline, {this.traceId});

  final ReportDecline decline;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Autre refus définitif (401, 400, autre 4xx) : à écrire sous le champ. La clé
/// d'idempotence de ce geste est épuisée.
final class ReportRefused extends ReportResult {
  const ReportRefused(this.failure, {this.traceId});

  final ReportFailure failure;
  final String? traceId;
}

/// La demande n'a pas abouti et peut être renvoyée avec la MÊME clé : coupure ([offline])
/// ou panne passagère. Rien n'est gardé sur le téléphone. Une coupure pendant l'envoi ne
/// prouve pas que le cœur n'a rien reçu : l'écran le dit « pas confirmé ».
///
/// ATTENTION : le cœur a pu enregistrer le signalement sans que la réponse arrive (délai
/// dépassé, 5xx) : le rejeu avec la même clé le dira.
final class ReportRetry extends ReportResult {
  const ReportRetry({required this.offline, this.failure, this.traceId});

  /// Vrai si la connexion a manqué (pas de réseau, ou coupure pendant l'envoi).
  final bool offline;

  /// Cause à écrire quand le cœur a répondu ; `null` sans réseau.
  final ReportFailure? failure;
  final String? traceId;
}

/// Accès de l'écran de signalement au cœur. Remplaçable en test ([reportGatewayProvider]).
///
/// Le signalement part en APPEL DIRECT, jamais en file locale (décision du product owner
/// titulaire du 15 décembre 2026) : sans réseau, l'envoi est inactif et rien n'est gardé.
abstract interface class ReportGateway {
  /// Envoie le signalement [description] de la course [rideId]. [idempotencyKey] est générée
  /// une fois par essai par l'appelant et réutilisée telle quelle à chaque renvoi du même
  /// essai. Ne lève pas pour une coupure ou un refus : ils sont rendus par [ReportResult].
  Future<ReportResult> report(
    String rideId, {
    required String description,
    required String idempotencyKey,
  });
}

/// Appel direct utilisé par [ApiReportGateway] ; la version réelle ([ApiReportTransport])
/// s'appuie sur le client d'API du socle, les tests fournissent un faux.
abstract interface class ReportTransport {
  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey});
}

/// [ReportTransport] du socle : client d'API de la session.
class ApiReportTransport implements ReportTransport {
  const ApiReportTransport(this.client, {required this.reads});

  final ApiClient client;

  /// Envoi sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de session). L'envoi
  /// rejoué après un renouvellement garde sa clé d'idempotence et son corps.
  final SessionReads reads;

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) =>
      reads.run(() => client.post(path, body: body, idempotencyKey: idempotencyKey));
}

/// Signalement d'après le contrat : `reportRideIssue` (`docs/api/openapi.yaml`), schéma
/// `ReportCreate` (`rideId`, `description`).
class ApiReportGateway implements ReportGateway {
  const ApiReportGateway(this._transport);

  final ReportTransport _transport;

  /// Code du refus « course non signalable » (`409`) rendu par le cœur.
  static const String notReportableCode = 'RIDE_NOT_FINISHED';

  /// Chemin de l'opération (la course est dans le corps).
  static String get path => ApiOperation.reportRideIssue.path;

  @override
  Future<ReportResult> report(
    String rideId, {
    required String description,
    required String idempotencyKey,
  }) async {
    final ApiResponse response;
    try {
      response = await _transport.post(
        path,
        body: <String, Object>{'rideId': rideId, 'description': description},
        idempotencyKey: idempotencyKey,
      );
    } on NetworkUnavailable catch (unavailable) {
      // Délai dépassé : le cœur a pu enregistrer le signalement sans que la réponse arrive.
      // Issue incertaine, jamais « pas de réseau ».
      if (unavailable.reason == NetworkFailure.timeout) {
        return const ReportRetry(offline: false, failure: ReportFailure.serverBusy);
      }
      return const ReportRetry(offline: true);
    } on TokenRefreshUnavailable {
      // Point de jeton de Keycloak en panne (ADR 0040, point 7) : la session reste ouverte, la
      // demande se renvoie avec la même clé, « pas confirmé » (jamais « pas de réseau »).
      return const ReportRetry(offline: false, failure: ReportFailure.serverBusy);
    } on ApiProblem catch (problem) {
      if (problem.status == 409 && problem.code == notReportableCode) {
        return ReportDeclined(ReportDecline.notReportable, traceId: problem.traceId);
      }
      if (problem.canRetryWithSameKey) {
        final bool inProgress = problem.code == ApiProblem.keyInProgress;
        return ReportRetry(
          offline: false,
          failure: inProgress ? ReportFailure.inProgress : ReportFailure.serverBusy,
          traceId: problem.traceId,
        );
      }
      return _refusalOf(problem);
    }
    // « Enregistré » seulement sur `201` (réponse mémorisée rejouée comprise). Toute autre
    // réponse de succès est inattendue : rien n'est affirmé, la clé est gardée.
    if (response.status != 201) {
      return const ReportRetry(offline: false, failure: ReportFailure.unexpected);
    }
    return const ReportSaved();
  }

  /// Refus définitif rangé pour l'interface, d'après le traitement d'erreur de la feature
  /// « course » (`rideFailureFromProblem`) ; ce qui n'a pas de texte propre ici devient
  /// [ReportFailure.refused].
  static ReportResult _refusalOf(ApiProblem problem) => switch (rideFailureFromProblem(problem)) {
    RideFailure.forbidden => ReportDeclined(ReportDecline.forbidden, traceId: problem.traceId),
    RideFailure.notFound => ReportDeclined(ReportDecline.notFound, traceId: problem.traceId),
    RideFailure.sessionRequired => ReportRefused(
      ReportFailure.sessionRequired,
      traceId: problem.traceId,
    ),
    _ => ReportRefused(ReportFailure.refused, traceId: problem.traceId),
  };
}

/// Accès au cœur de l'écran de signalement. Par défaut, le client d'API de la session
/// (`outboxApiClientProvider`) que l'app fournit ; aucune file locale. Les tests
/// remplacent ce provider par un faux.
final Provider<ReportGateway> reportGatewayProvider = Provider<ReportGateway>(
  (Ref ref) => ApiReportGateway(
    ApiReportTransport(ref.watch(outboxApiClientProvider), reads: ref.watch(sessionReadsProvider)),
  ),
);
