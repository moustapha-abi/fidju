import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_queue.dart';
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

/// Fausse file locale de l'alerte : le test décide de chaque réponse, des alertes gardées et des
/// résultats que la file publie.
class FakeAlertQueue implements AlertQueue {
  /// Réponse de [send] ; par défaut, l'alerte est gardée sous la clé [keyOf] de la course.
  AlertResult Function()? answer;

  /// Exception levée par [send] (lecture ou écriture de la file impossible).
  Object? error;

  /// Si posé, [send] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Alertes demandées : une course par appel.
  final List<String> sent = <String>[];

  /// Relances immédiates demandées.
  int retries = 0;

  /// Abonnements à la liste des alertes gardées (un par suivi de la file).
  int watchers = 0;

  /// Alertes mises en file avant ce moment sont trop anciennes (âge maximal dépassé).
  DateTime? expiredBefore;

  List<PendingAlert> _current = <PendingAlert>[];
  final StreamController<List<PendingAlert>> _pending =
      StreamController<List<PendingAlert>>.broadcast();
  final StreamController<AlertOutcome> _outcomes = StreamController<AlertOutcome>.broadcast();

  /// Clé de l'alerte gardée d'une course.
  static String keyOf(String rideId) => 'cle-$rideId';

  /// La file contient maintenant [alerts] : la liste est publiée.
  void setPending(List<PendingAlert> alerts) {
    _current = alerts;
    _pending.add(alerts);
  }

  /// La file publie le résultat définitif de l'alerte de clé [key].
  void emit(String key, AlertResult result) => _outcomes.add(AlertOutcome(key, result));

  @override
  Future<AlertResult> send(String rideId) async {
    sent.add(rideId);
    if (gate != null) await gate!.future;
    if (error != null) throw error!;
    return answer?.call() ?? AlertQueued(keyOf(rideId));
  }

  @override
  Stream<List<PendingAlert>> watchPending() => Stream<List<PendingAlert>>.multi((
    MultiStreamController<List<PendingAlert>> controller,
  ) {
    watchers++;
    controller.add(_current);
    final StreamSubscription<List<PendingAlert>> subscription = _pending.stream.listen(
      controller.add,
    );
    controller.onCancel = subscription.cancel;
  });

  @override
  Stream<AlertOutcome> get outcomes => _outcomes.stream;

  @override
  Future<void> retryNow() async {
    retries++;
  }

  @override
  bool isExpired(DateTime createdAt) =>
      expiredBefore != null && createdAt.isBefore(expiredBefore!);
}

/// Alerte gardée de [rideId], mise en file à [createdAt] (UTC).
PendingAlert pendingAlert(String ride, {DateTime? createdAt}) => PendingAlert(
  idempotencyKey: FakeAlertQueue.keyOf(ride),
  rideId: ride,
  createdAt: createdAt ?? DateTime.utc(2026, 12, 18, 9),
);

/// Conteneur de test du contrôleur : faux accès au cœur, faux état du réseau, et, si [queue]
/// est donnée, la file locale ouverte.
ProviderContainer alertContainer(
  FakeAlertGateway gateway, {
  FakeNetworkStatus? network,
  FakeSession? session,
  FakeAlertQueue? queue,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
      alertGatewayProvider.overrideWithValue(gateway),
      if (queue != null) alertQueueProvider.overrideWithValue(queue),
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
  FakeAlertQueue? queue,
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
      if (queue != null) alertQueueProvider.overrideWithValue(queue),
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
