import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';

/// Pourquoi une demande gardée en file n'est pas encore partie.
enum ReceiptSmsWait {
  /// Sans réseau, ou sans réponse du cœur.
  offline,

  /// `429 RATE_LIMITED` : limite d'envois atteinte ou envoi pas encore ouvert.
  limited,

  /// En attente d'un nouvel essai.
  pending,
}

/// Pourquoi la demande a échoué.
enum ReceiptSmsFailure {
  /// Cœur injoignable, demande non gardée.
  offline,

  /// `429`, demande non gardée.
  limited,

  /// `409 RIDE_NOT_PAID`.
  notPaid,

  /// `422 RECEIPT_RECIPIENT_UNKNOWN`.
  noRecipient,

  /// `401` ou session changée.
  session,

  /// `403`.
  forbidden,

  /// `404`.
  notFound,

  /// Panne ou réponse inattendue.
  unavailable;

  /// Vrai si un nouvel essai du passager peut aboutir.
  bool get canRetry => this == offline || this == limited || this == unavailable;
}

/// Résultat d'une demande du reçu par SMS.
sealed class ReceiptSmsResult {
  const ReceiptSmsResult();
}

/// `202` : envoi du SMS demandé.
final class ReceiptSmsSent extends ReceiptSmsResult {
  const ReceiptSmsSent(this.maskedPhone);

  /// Numéro masqué par le cœur ; `null` s'il n'est pas lisible dans la réponse.
  final String? maskedPhone;
}

/// Gardée dans la file locale : elle repartira avec la même clé.
final class ReceiptSmsKept extends ReceiptSmsResult {
  const ReceiptSmsKept(this.idempotencyKey, this.wait);

  final String idempotencyKey;
  final ReceiptSmsWait wait;
}

final class ReceiptSmsRefused extends ReceiptSmsResult {
  const ReceiptSmsRefused(this.failure);

  final ReceiptSmsFailure failure;
}

/// Résultat définitif, arrivé après coup, d'une demande gardée.
typedef ReceiptSmsOutcome = ({String idempotencyKey, ReceiptSmsResult result});

/// Demande d'envoi du reçu par SMS (`sendRideReceiptSms`). Aucun destinataire n'est transmis :
/// le cœur n'envoie qu'au numéro de la course. Remplaçable en test
/// ([receiptSmsSenderProvider]).
abstract interface class ReceiptSmsSender {
  /// Demande le reçu de la course [rideId]. Ne lève pas pour une coupure ou un refus.
  Future<ReceiptSmsResult> send(String rideId);

  /// Demande gardée pour la course [rideId], ou `null` ; vide sans file locale.
  Stream<ReceiptSmsKept?> watch(String rideId);

  /// Résultats définitifs des demandes gardées ; vide sans file locale.
  Stream<ReceiptSmsOutcome> get outcomes;
}

/// Chemin de la demande pour la course [rideId].
String receiptSmsPath(String rideId) =>
    ApiOperation.sendRideReceiptSms.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

/// Lit une réponse de succès (`202`, schéma `ReceiptSmsDispatch`).
ReceiptSmsResult receiptSmsAccepted(ApiResponse response) {
  if (response.status != 202) return const ReceiptSmsRefused(ReceiptSmsFailure.unavailable);
  final Object? json = response.json;
  final Object? phone = json is Map<String, Object?> ? json['recipientPhoneMasked'] : null;
  return ReceiptSmsSent(phone is String && phone.isNotEmpty ? phone : null);
}

/// Range un refus du cœur.
ReceiptSmsFailure receiptSmsFailure(ApiProblem problem) => switch (problem.status) {
  401 => ReceiptSmsFailure.session,
  403 => ReceiptSmsFailure.forbidden,
  404 => ReceiptSmsFailure.notFound,
  409 when problem.code == 'RIDE_NOT_PAID' => ReceiptSmsFailure.notPaid,
  422 when problem.code == 'RECEIPT_RECIPIENT_UNKNOWN' => ReceiptSmsFailure.noRecipient,
  429 => ReceiptSmsFailure.limited,
  _ => ReceiptSmsFailure.unavailable,
};

/// Envoi direct, quand la base locale ne s'est pas ouverte. La clé d'une course est gardée en
/// mémoire tant que le cœur n'a pas répondu définitivement : un nouvel essai ne crée pas un
/// second envoi.
class DirectReceiptSmsSender implements ReceiptSmsSender {
  DirectReceiptSmsSender(this.client, {this.runner});

  final ApiClient client;
  final SessionRequestRunner? runner;

  final Map<String, String> _keys = <String, String>{};

  @override
  Future<ReceiptSmsResult> send(String rideId) async {
    final String key = _keys.putIfAbsent(rideId, IdempotencyKey.generate);
    try {
      Future<ApiResponse> post() => client.post(receiptSmsPath(rideId), idempotencyKey: key);
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(post) : await post();
      _keys.remove(rideId);
      return receiptSmsAccepted(response);
    } on NetworkUnavailable {
      return const ReceiptSmsRefused(ReceiptSmsFailure.offline);
    } on ApiProblem catch (problem) {
      if (!problem.canRetryWithSameKey) _keys.remove(rideId);
      return ReceiptSmsRefused(receiptSmsFailure(problem));
    } on SessionChanged {
      return const ReceiptSmsRefused(ReceiptSmsFailure.session);
    } on Object {
      return const ReceiptSmsRefused(ReceiptSmsFailure.unavailable);
    }
  }

  @override
  Stream<ReceiptSmsKept?> watch(String rideId) => const Stream<ReceiptSmsKept?>.empty();

  @override
  Stream<ReceiptSmsOutcome> get outcomes => const Stream<ReceiptSmsOutcome>.empty();
}

/// Envoi direct par défaut ; `main()` le remplace par la file locale
/// (`passengerOutboxOverrides`).
final Provider<ReceiptSmsSender> receiptSmsSenderProvider = Provider<ReceiptSmsSender>(
  (Ref ref) => DirectReceiptSmsSender(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
