import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import 'receipt_models.dart';

/// Résultat d'une lecture du reçu.
sealed class ReceiptResult {
  const ReceiptResult();
}

final class ReceiptLoaded extends ReceiptResult {
  const ReceiptLoaded(this.receipt);

  final Receipt receipt;
}

final class ReceiptFailed extends ReceiptResult {
  const ReceiptFailed(this.failure);

  final ReceiptFailure failure;
}

/// Accès de l'écran du reçu au cœur. Remplaçable en test ([receiptGatewayProvider]).
abstract interface class ReceiptGateway {
  /// Lit le reçu de la course [rideId]. Ne lève pas pour une coupure ou un refus : ils sont
  /// rendus par [ReceiptFailed].
  Future<ReceiptResult> fetch(String rideId);
}

/// Reçu d'après le contrat : `getRideReceipt` (`docs/api/openapi.yaml`). Lecture seule, sans
/// clé d'idempotence ni file locale ; aucune réponse n'est écrite sur l'appareil ni journalisée.
class ApiReceiptGateway implements ReceiptGateway {
  const ApiReceiptGateway(this.client, {this.runner});

  final ApiClient client;

  /// Renouvellement des jetons sur `401` (voir [SessionRequestRunner]).
  final SessionRequestRunner? runner;

  @override
  Future<ReceiptResult> fetch(String rideId) async {
    final String path = ApiOperation.getRideReceipt.path.replaceFirst(
      '{rideId}',
      Uri.encodeComponent(rideId),
    );
    try {
      Future<ApiResponse> send() => client.get(path);
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      if (response.status != 200) return const ReceiptFailed(ReceiptFailure.unavailable);
      final Receipt receipt = Receipt.fromJson(response.json);
      // Jamais le reçu d'une autre course que celle demandée.
      if (receipt.rideId != rideId) return const ReceiptFailed(ReceiptFailure.unavailable);
      return ReceiptLoaded(receipt);
    } on NetworkUnavailable catch (e) {
      return ReceiptFailed(
        e.reason == NetworkFailure.unreachable
            ? ReceiptFailure.offline
            : ReceiptFailure.unavailable,
      );
    } on ApiProblem catch (e) {
      return ReceiptFailed(switch (e.status) {
        401 => ReceiptFailure.session,
        403 => ReceiptFailure.forbidden,
        404 => ReceiptFailure.notFound,
        409 when e.code == 'RIDE_NOT_PAID' => ReceiptFailure.notPaid,
        _ => ReceiptFailure.unavailable,
      });
    } on FormatException {
      return const ReceiptFailed(ReceiptFailure.unavailable);
    }
  }
}

/// Accès au cœur du reçu. Les tests remplacent ce provider par un faux.
final Provider<ReceiptGateway> receiptGatewayProvider = Provider<ReceiptGateway>(
  (Ref ref) => ApiReceiptGateway(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
