import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import '../ride/tracking/tracked_ride.dart';
import 'wave_payment_models.dart';

/// Lecture des paiements d'une course.
sealed class PaymentsResult {
  const PaymentsResult();
}

final class PaymentsLoaded extends PaymentsResult {
  const PaymentsLoaded(this.payments);

  /// Par date de création croissante (contrat).
  final List<RidePayment> payments;
}

final class PaymentsUnavailable extends PaymentsResult {
  const PaymentsUnavailable({this.offline = false});

  /// Le serveur n'a pas pu être joint.
  final bool offline;
}

/// Refus définitif d'une demande de paiement : la clé est épuisée.
enum CheckoutRefusal {
  /// `409 PAYMENT_IN_PROGRESS`.
  inProgress,

  /// `409 PAYMENT_ALREADY_COMPLETED`.
  alreadyCompleted,

  /// `422 PAYMENT_PROVIDER_NOT_AVAILABLE`.
  providerClosed,

  /// `409 PAYMENT_NOT_ALLOWED_IN_STATUS`, ou tout autre refus définitif.
  notPayable,
}

/// Résultat de `initiateMobileMoneyPayment`.
sealed class CheckoutResult {
  const CheckoutResult();
}

final class CheckoutCreated extends CheckoutResult {
  const CheckoutCreated(this.payment, {this.replayed = false});

  final RidePayment payment;

  /// Réponse mémorisée rejouée : le paiement a pu changer depuis.
  final bool replayed;
}

final class CheckoutRefused extends CheckoutResult {
  const CheckoutRefused(this.refusal);

  final CheckoutRefusal refusal;
}

/// `502 PAYMENT_PROVIDER_ERROR` : le cœur n'a rien écrit ; la même clé reste valable.
final class CheckoutProviderError extends CheckoutResult {
  const CheckoutProviderError();
}

/// Pas de réponse utilisable : le cœur a pu créer la session. Le renvoi porte la même clé.
final class CheckoutUnconfirmed extends CheckoutResult {
  const CheckoutUnconfirmed();
}

/// Résultat du passage en espèces.
sealed class CashChoiceResult {
  const CashChoiceResult();
}

final class CashChosen extends CashChoiceResult {
  const CashChosen(this.ride);

  final TrackedRide ride;
}

final class CashAlreadyPaid extends CashChoiceResult {
  const CashAlreadyPaid();
}

final class CashUnconfirmed extends CashChoiceResult {
  const CashUnconfirmed();
}

/// Accès au cœur du paiement en ligne. Remplaçable en test ([wavePaymentGatewayProvider]).
/// Aucune méthode ne lève pour une coupure ou un refus. Rien n'est mis en file ni journalisé.
abstract interface class WavePaymentGateway {
  Future<PaymentsResult> list(String rideId);

  Future<CheckoutResult> initiate(String rideId, {required String idempotencyKey});

  Future<CashChoiceResult> chooseCash(String rideId, {required String idempotencyKey});
}

/// Paiement d'après le contrat (`docs/api/openapi.yaml`).
class ApiWavePaymentGateway implements WavePaymentGateway {
  const ApiWavePaymentGateway(this.client, {this.runner});

  /// Garde-fou de lecture : nombre maximal de pages suivies.
  static const int _maxPages = 10;

  final ApiClient client;

  /// Renouvellement des jetons sur `401` (voir [SessionRequestRunner]).
  final SessionRequestRunner? runner;

  Future<ApiResponse> _run(Future<ApiResponse> Function() send) {
    final SessionRequestRunner? runner = this.runner;
    return runner != null ? runner.run(send) : send();
  }

  String _path(ApiOperation operation, String rideId) =>
      operation.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  @override
  Future<PaymentsResult> list(String rideId) async {
    final String path = _path(ApiOperation.listRidePayments, rideId);
    try {
      final List<RidePayment> payments = <RidePayment>[];
      String? cursor;
      for (int page = 0; page < _maxPages; page++) {
        final String? current = cursor;
        final ApiResponse response = await _run(
          () => client.get(
            path,
            query: current == null ? null : <String, String>{'cursor': current},
          ),
        );
        final Object? json = response.json;
        if (response.status != 200 || json is! Map<String, Object?>) {
          return const PaymentsUnavailable();
        }
        final Object? items = json['items'];
        if (items is! List<Object?>) return const PaymentsUnavailable();
        for (final Object? item in items) {
          final RidePayment payment = RidePayment.fromJson(item);
          // Jamais le paiement d'une autre course.
          if (payment.rideId != rideId) return const PaymentsUnavailable();
          payments.add(payment);
        }
        final Object? next = json['nextCursor'];
        if (next is! String) return PaymentsLoaded(payments);
        cursor = next;
      }
      return const PaymentsUnavailable();
    } on NetworkUnavailable catch (e) {
      return PaymentsUnavailable(offline: e.reason == NetworkFailure.unreachable);
    } on ApiProblem {
      return const PaymentsUnavailable();
    } on FormatException {
      return const PaymentsUnavailable();
    }
  }

  @override
  Future<CheckoutResult> initiate(String rideId, {required String idempotencyKey}) async {
    try {
      final ApiResponse response = await _run(
        () => client.post(
          ApiOperation.initiateMobileMoneyPayment.path,
          body: <String, Object?>{'rideId': rideId, 'provider': 'WAVE'},
          idempotencyKey: idempotencyKey,
        ),
      );
      if (response.status != 201) return const CheckoutUnconfirmed();
      final RidePayment payment = RidePayment.fromJson(response.json);
      if (payment.rideId != rideId || !payment.isOnlineWave) return const CheckoutUnconfirmed();
      return CheckoutCreated(payment, replayed: response.replayed);
    } on NetworkUnavailable {
      return const CheckoutUnconfirmed();
    } on ApiProblem catch (e) {
      if (e.status == 502 && e.code == 'PAYMENT_PROVIDER_ERROR') {
        return const CheckoutProviderError();
      }
      // Clé à garder : traitement en cours, débit limité, panne ou session à renouveler.
      if (e.canRetryWithSameKey || e.status == 401) return const CheckoutUnconfirmed();
      return CheckoutRefused(switch (e.code) {
        'PAYMENT_IN_PROGRESS' => CheckoutRefusal.inProgress,
        'PAYMENT_ALREADY_COMPLETED' => CheckoutRefusal.alreadyCompleted,
        'PAYMENT_PROVIDER_NOT_AVAILABLE' => CheckoutRefusal.providerClosed,
        _ => CheckoutRefusal.notPayable,
      });
    } on FormatException {
      return const CheckoutUnconfirmed();
    }
  }

  @override
  Future<CashChoiceResult> chooseCash(String rideId, {required String idempotencyKey}) async {
    final String path = _path(ApiOperation.changeRidePaymentMethod, rideId);
    try {
      final ApiResponse response = await _run(
        () => client.put(
          path,
          body: <String, Object?>{'paymentMethod': 'CASH'},
          idempotencyKey: idempotencyKey,
        ),
      );
      if (response.status != 200) return const CashUnconfirmed();
      final TrackedRide ride = TrackedRide.fromJson(response.json);
      return ride.id == rideId ? CashChosen(ride) : const CashUnconfirmed();
    } on NetworkUnavailable {
      return const CashUnconfirmed();
    } on ApiProblem catch (e) {
      return e.code == 'PAYMENT_ALREADY_COMPLETED'
          ? const CashAlreadyPaid()
          : const CashUnconfirmed();
    } on FormatException {
      return const CashUnconfirmed();
    }
  }
}

/// Accès au cœur du paiement. Les tests remplacent ce provider par un faux.
final Provider<WavePaymentGateway> wavePaymentGatewayProvider = Provider<WavePaymentGateway>(
  (Ref ref) => ApiWavePaymentGateway(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
