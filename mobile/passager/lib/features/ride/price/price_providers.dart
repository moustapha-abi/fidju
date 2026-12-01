import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../departure/departure_state.dart';
import '../destination/destination_providers.dart';
import '../destination/landmark.dart';
import 'price_api.dart';
import 'price_estimate.dart';

/// Client d'API de l'estimation affichée. Sans jeton : le prix se voit avant toute
/// connexion (ADR 0061, décision 3) et il est le même pour tous (tarif unique).
/// Au moment de commander, l'estimation est redemandée avec le jeton
/// (`orderPriceApiProvider`), car seule celle-ci est reprise par le cœur.
final Provider<PriceApi> priceApiProvider = Provider<PriceApi>((Ref ref) {
  final ApiClient client = ApiClient(config: ApiConfig.fromEnvironment());
  ref.onDispose(client.close);
  return PriceApi(client);
});

/// Départ et destination choisis, ou `null` tant que l'un des deux manque.
/// Se recalcule quand le passager change l'un ou l'autre.
final Provider<PriceRequest?> priceRequestProvider = Provider<PriceRequest?>((Ref ref) {
  final GeoPoint? pickup = ref.watch(departurePointProvider);
  final DestinationSelection? destination = ref.watch(destinationSelectionProvider);
  if (pickup == null || destination == null) return null;
  return PriceRequest(pickup: pickup, dropoff: destination.point);
});

/// Estimation du prix pour le trajet choisi.
///
/// Libérée dès que l'écran se ferme : l'estimation n'est gardée nulle part
/// (ADR 0063, décision 10 ; ADR 0068, point 6), et un prix revu à l'ouverture
/// suivante est celui du tarif en vigueur. Les erreurs sont des [PriceFailure].
class PriceEstimateNotifier extends AsyncNotifier<PriceEstimate> {
  @override
  Future<PriceEstimate> build() async {
    final PriceRequest? request = ref.watch(priceRequestProvider);
    // L'écran n'observe l'estimation que lorsque le trajet est complet.
    if (request == null) throw const PriceFailure(PriceFailureKind.failed);
    return ref.read(priceApiProvider).estimate(request);
  }

  /// Redemande le prix après une erreur.
  void retry() => ref.invalidateSelf();
}

/// Estimation du prix. Aucune relance automatique : l'état d'erreur propose
/// « Réessayer » (chaque appel sans compte compte dans la limite de débit).
final priceEstimateProvider = AsyncNotifierProvider.autoDispose<PriceEstimateNotifier, PriceEstimate>(
  PriceEstimateNotifier.new,
  retry: (int retryCount, Object error) => null,
);

/// Modes de paiement que le passager peut choisir à la commande.
///
/// Orange Money n'y figure pas : l'écran l'affiche grisé « Bientôt », sans le
/// proposer, car `createPassengerRide` le refuse au lot 1
/// (`PAYMENT_PROVIDER_NOT_AVAILABLE`, ADR 0009).
enum PassengerPaymentMethod {
  /// Wave : payé depuis l'app après la course.
  wave('WAVE'),

  /// Espèces : payées au chauffeur.
  cash('CASH');

  const PassengerPaymentMethod(this.apiValue);

  /// Valeur du schéma `PaymentMethod` du contrat.
  final String apiValue;

  /// Mode correspondant à la valeur [value] du contrat, ou `null` s'il n'est pas
  /// proposé au passager (Orange Money, valeur inconnue).
  static PassengerPaymentMethod? fromApi(Object? value) {
    for (final PassengerPaymentMethod method in values) {
      if (method.apiValue == value) return method;
    }
    return null;
  }
}

/// Mode de paiement choisi : une intention, rien n'est débité (ADR 0009).
/// Aucun mode n'est choisi d'avance. Gardé en mémoire seulement, pour que le
/// choix survive à un retour sur l'écran de la destination.
class PaymentChoiceNotifier extends Notifier<PassengerPaymentMethod?> {
  @override
  PassengerPaymentMethod? build() => null;

  /// Retient [method].
  void choose(PassengerPaymentMethod method) => state = method;

  /// Oublie le choix : le mode est remis à zéro une fois la commande passée,
  /// pour que la course suivante ne parte jamais avec un mode choisi avant.
  void reset() => state = null;
}

/// Mode de paiement choisi, `null` tant que le passager n'a pas choisi.
final NotifierProvider<PaymentChoiceNotifier, PassengerPaymentMethod?> paymentChoiceProvider =
    NotifierProvider<PaymentChoiceNotifier, PassengerPaymentMethod?>(PaymentChoiceNotifier.new);
