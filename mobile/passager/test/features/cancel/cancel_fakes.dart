import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/cancel/cancel_gateway.dart';
import 'package:passager/features/cancel/cancel_models.dart';
import 'package:passager/features/cancel/cancel_screen.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/order/support.dart' show FakeSession, pumpFrames, rideId, signedInSession;
import '../ride/tracking/support.dart';

export '../alert/alert_fakes.dart' show FakeNetworkStatus, fitsInFrame, frTexts;
export '../ride/order/support.dart' show FakeSession, pumpFrames, rideId, signedInSession;

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeCancelGateway implements CancelGateway {
  /// Réponse de [cancel] ; par défaut, le cœur répond `200`.
  CancelResult Function()? answer;

  /// Exception levée par [cancel] (erreur interne).
  Object? error;

  /// Si posé, [cancel] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Demandes parties : course, motif et clé d'idempotence.
  final List<(String rideId, String reason, String key)> sent = <(String, String, String)>[];

  @override
  Future<CancelResult> cancel(
    String rideId, {
    required String reason,
    required String idempotencyKey,
  }) async {
    sent.add((rideId, reason, idempotencyKey));
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    if (error != null) throw error!;
    return answer?.call() ?? const CancelDone(null);
  }
}

/// Course suivie de test.
TrackedRide trackedRide({String status = 'ACCEPTEE', String id = rideId, int revision = 2}) =>
    TrackedRide(
      id: id,
      status: status,
      revision: revision,
      amountDueXof: 500,
      paymentMethod: PassengerPaymentMethod.wave,
      destinationName: 'Gare routière',
    );

/// Suivi simulé pour les tests du contrôleur : ne lit rien, retient ce qu'on lui demande.
class FakeTracking extends RideTrackingController {
  FakeTracking([this.initial]);

  final TrackedRide? initial;

  /// Réponse de [reload] et de [refresh] : la relecture réussit-elle ?
  bool readSucceeds = true;

  /// Si posé, [reload] attend ce signal : la relecture du « Retour au suivi » est en cours.
  Completer<void>? reloadGate;

  /// Appels reçus, dans l'ordre : `reload`, `refresh`, `apply`.
  final List<String> calls = <String>[];

  @override
  TrackingState build() => TrackingState(ride: initial);

  @override
  Future<bool> reload() async {
    calls.add('reload');
    final Completer<void>? held = reloadGate;
    if (held != null) await held.future;
    return readSucceeds;
  }

  @override
  Future<bool> refresh({bool resync = false}) async {
    calls.add('refresh');
    return readSucceeds;
  }

  @override
  void applyRide(TrackedRide incoming) {
    calls.add('apply');
    state = TrackingState(ride: incoming);
  }

  /// Le suivi reçoit une course (ou aucune).
  void setRide(TrackedRide? ride) => state = TrackingState(ride: ride);
}

/// Conteneur de test du contrôleur : faux accès au cœur, faux réseau, faux suivi.
ProviderContainer cancelContainer(
  FakeCancelGateway gateway, {
  FakeNetworkStatus? network,
  FakeSession? session,
  FakeTracking? tracking,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
      cancelGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideTrackingProvider.overrideWith(() => tracking ?? FakeTracking(trackedRide())),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Suivi d'une course au [status] donné, avec ses faux accès au cœur de l'annulation et au
/// réseau. Cadre de 360 × 800 dp.
Future<ProviderContainer> pumpCancelTracking(
  WidgetTester tester, {
  required FakeCancelGateway gateway,
  FakeNetworkStatus? network,
  TrackingBackend? backend,
  String status = 'ACCEPTEE',
  double textScale = 1,
  List<Override> overrides = const <Override>[],
}) {
  final bool assigned = status == 'ACCEPTEE' || status == 'SUR_PLACE' || status == 'EN_COURSE';
  final TrackingBackend core =
      backend ??
      (TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            status: status,
            driver: assigned ? driverJson() : null,
            vehicle: assigned ? vehicleJson() : null,
          ),
        ));
  return pumpTracking(
    tester,
    backend: core,
    textScale: textScale,
    overrides: <Override>[
      cancelGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      ...overrides,
    ],
  );
}

/// Porte « Annuler la demande » (recherche, attente de l'opérateur).
const ValueKey<String> requestDoorKey = ValueKey<String>('tracking-cancel-request');

/// Porte « Annuler » (`ACCEPTEE`, `SUR_PLACE`).
const ValueKey<String> rideDoorKey = ValueKey<String>('tracking-cancel-ride');

const ValueKey<String> cancelTitleKey = ValueKey<String>('cancel-title');
const ValueKey<String> cancelStatusKey = ValueKey<String>('cancel-status');
const ValueKey<String> cancelConfirmKey = ValueKey<String>('cancel-confirm');
const ValueKey<String> cancelBackKey = ValueKey<String>('cancel-back');

/// Touche [key] (en la rendant visible d'abord), puis laisse passer les images.
Future<void> tapKey(WidgetTester tester, Key key) async {
  final Finder finder = find.byKey(key);
  await tester.ensureVisible(finder);
  await tester.pump();
  await tester.tap(finder);
  await pumpFrames(tester);
}

/// Touche la porte d'entrée [door] : l'écran d'annulation s'ouvre.
Future<void> openCancelScreen(WidgetTester tester, {Key door = rideDoorKey}) =>
    tapKey(tester, door);

/// Touche la raison [reason].
Future<void> chooseReason(WidgetTester tester, CancelReason reason) =>
    tapKey(tester, ValueKey<String>('cancel-reason-${reason.name}'));

/// Vrai quand le bouton de clé [key] répond au toucher.
bool isButtonActive(WidgetTester tester, Key key) =>
    tester.widget<TextButton>(find.descendant(of: find.byKey(key), matching: find.byType(TextButton)).first).onPressed != null;

/// Texte de la ligne d'état.
String statusText(WidgetTester tester) => tester
    .widget<Text>(find.descendant(of: find.byKey(cancelStatusKey), matching: find.byType(Text)))
    .data!;

/// Raison par défaut des essais.
const CancelReason defaultReason = CancelReason.waitTooLong;

/// Libellé envoyé pour la raison par défaut.
String defaultReasonLabel() => cancelReasonLabel(lookupAppLocalizations(const Locale('fr')), defaultReason);
