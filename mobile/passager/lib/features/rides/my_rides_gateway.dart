import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import 'my_rides_models.dart';

/// Pourquoi la liste n'a pas pu être lue.
enum MyRidesFailure {
  /// Aucun réseau.
  offline,

  /// Délai dépassé, panne du serveur ou réponse illisible.
  unavailable,

  /// `401` : session absente ou refusée.
  session,

  /// `403` : réessayer ne changerait rien.
  forbidden,
}

/// Résultat d'une lecture d'une page.
sealed class MyRidesResult {
  const MyRidesResult();
}

final class MyRidesPage extends MyRidesResult {
  const MyRidesPage(this.rides, {this.nextCursor});

  /// De la plus récente à la plus ancienne.
  final List<MyRide> rides;

  /// Curseur de la page suivante ; `null` sur la dernière page.
  final String? nextCursor;
}

final class MyRidesFailed extends MyRidesResult {
  const MyRidesFailed(this.failure);

  final MyRidesFailure failure;
}

/// Accès de « Mes courses » au cœur. Remplaçable en test ([myRidesGatewayProvider]).
abstract interface class MyRidesGateway {
  /// Lit la première page, ou celle qui suit [cursor]. Ne lève pas pour une coupure ou un
  /// refus : ils sont rendus par [MyRidesFailed].
  Future<MyRidesResult> fetch({String? cursor});
}

/// `listRides` du contrat (`docs/api/openapi.yaml`), taille de page par défaut. Aucune réponse
/// n'est écrite sur l'appareil ni journalisée.
class ApiMyRidesGateway implements MyRidesGateway {
  const ApiMyRidesGateway(this.client, {this.runner});

  final ApiClient client;

  /// Renouvellement des jetons sur `401` (voir [SessionRequestRunner]).
  final SessionRequestRunner? runner;

  @override
  Future<MyRidesResult> fetch({String? cursor}) async {
    try {
      Future<ApiResponse> send() => client.get(
        ApiOperation.listRides.path,
        query: cursor == null ? null : <String, String>{'cursor': cursor},
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      final Object? json = response.json;
      if (json is! Map<String, Object?>) {
        return const MyRidesFailed(MyRidesFailure.unavailable);
      }
      final Object? items = json['items'];
      if (items is! List<Object?>) return const MyRidesFailed(MyRidesFailure.unavailable);
      final List<MyRide> rides = <MyRide>[];
      for (final Object? item in items) {
        try {
          rides.add(MyRide.fromJson(item));
        } on FormatException {
          // Une course illisible ne cache pas les autres.
          continue;
        }
      }
      final Object? next = json['nextCursor'];
      return MyRidesPage(rides, nextCursor: next is String && next.isNotEmpty ? next : null);
    } on NetworkUnavailable catch (e) {
      return MyRidesFailed(
        e.reason == NetworkFailure.unreachable
            ? MyRidesFailure.offline
            : MyRidesFailure.unavailable,
      );
    } on ApiProblem catch (e) {
      return MyRidesFailed(switch (e.status) {
        401 => MyRidesFailure.session,
        403 => MyRidesFailure.forbidden,
        _ => MyRidesFailure.unavailable,
      });
    }
  }
}

final Provider<MyRidesGateway> myRidesGatewayProvider = Provider<MyRidesGateway>(
  (Ref ref) => ApiMyRidesGateway(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
