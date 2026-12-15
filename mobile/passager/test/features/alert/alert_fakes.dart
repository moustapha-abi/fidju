import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../ride/order/support.dart' show FakeSession, pumpFrames, signedInSession;
import '../ride/tracking/support.dart';

export '../ride/order/support.dart' show rideId;

/// Textes français de l'app.
AppLocalizations frTexts() => lookupAppLocalizations(const Locale('fr'));

/// Faux état du réseau : le test le coupe ou le rétablit.
class FakeNetworkStatus implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  /// Réseau présent ; le test le met à faux pour un téléphone sans réseau.
  bool online = true;

  /// Si posé, la lecture de l'état du réseau échoue.
  Object? error;

  @override
  Future<bool> get isOnline async {
    if (error != null) throw error!;
    return online;
  }

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeAlertGateway implements AlertGateway {
  /// Réponse de [send] ; par défaut, le cœur répond `201`.
  AlertResult Function()? answer;

  /// Exception levée par [send] (erreur interne).
  Object? error;

  /// Si posé, [send] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Envois partis : course et clé d'idempotence.
  final List<(String rideId, String key)> sent = <(String, String)>[];

  @override
  Future<AlertResult> send(String rideId, {required String idempotencyKey}) async {
    sent.add((rideId, idempotencyKey));
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    return answer?.call() ?? const AlertSent();
  }
}

/// Conteneur de test du contrôleur : faux accès au cœur, faux état du réseau.
ProviderContainer alertContainer(
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeSession? session,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
      alertGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Suivi d'une course au [status] donné (par défaut `EN_COURSE`), avec ses faux
/// accès au cœur de l'alerte et au réseau. Cadre de 360 × 800 dp.
Future<ProviderContainer> pumpAlertTracking(
  WidgetTester tester, {
  required FakeAlertGateway gateway,
  FakeNetworkStatus? network,
  TrackingBackend? backend,
  String status = 'EN_COURSE',
  double textScale = 1,
}) {
  final TrackingBackend core =
      backend ??
      (TrackingBackend()
        ..rideScript.add(
          trackedRideJson(status: status, driver: driverJson(), vehicle: vehicleJson()),
        ));
  return pumpTracking(
    tester,
    backend: core,
    textScale: textScale,
    overrides: <Override>[
      alertGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
    ],
  );
}

/// Bouton « Alerte » du suivi.
const ValueKey<String> alertButtonKey = ValueKey<String>('tracking-alert');

/// Touche le bouton « Alerte » du suivi : la confirmation s'ouvre.
Future<void> openAlert(WidgetTester tester) async {
  await tester.ensureVisible(find.byKey(alertButtonKey));
  await tester.pump();
  await tester.tap(find.byKey(alertButtonKey));
  await pumpFrames(tester);
}

/// Touche un bouton de la fenêtre d'alerte.
Future<void> tapInDialog(WidgetTester tester, String key) async {
  final Finder finder = find.byKey(ValueKey<String>(key));
  await tester.ensureVisible(finder);
  await tester.pump();
  await tester.tap(finder);
  await pumpFrames(tester);
}

/// Fenêtre d'alerte (défilante).
final Finder alertDialogScroll = find.byKey(const ValueKey<String>('alert-dialog'));

/// Fait défiler la fenêtre d'alerte jusqu'en bas.
Future<void> scrollAlertDialogToBottom(WidgetTester tester) async {
  await tester.drag(alertDialogScroll, const Offset(0, -1000));
  await pumpFrames(tester);
}

/// Fait défiler le suivi jusqu'en bas.
Future<void> scrollTrackingToBottom(WidgetTester tester) async {
  await tester.drag(find.byType(SingleChildScrollView).first, const Offset(0, -1000));
  await pumpFrames(tester);
}

/// Vrai si [finder] tient entièrement dans le cadre de 360 × 800 dp des tests.
bool fitsInFrame(WidgetTester tester, Finder finder) {
  final Rect rect = tester.getRect(finder);
  return rect.top >= 0 && rect.bottom <= 800 && rect.left >= 0 && rect.right <= 360;
}
