import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/share/share_gateway.dart';
import 'package:passager/features/share/share_sheet.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/order/support.dart' show pumpFrames;
import '../ride/tracking/support.dart';

export '../alert/alert_fakes.dart' show FakeNetworkStatus, fitsInFrame, frTexts;
export '../ride/order/support.dart' show FakeSession, pumpFrames, rideId, signedInSession;

/// Numéro fictif de la maquette, et sa forme au contrat.
const String typedPhone = '77 000 00 21';
const String sentPhone = '+221770000021';

/// Adresse de lien fictive.
const String linkUrl = 'https://exemple.invalid/s/jeton-fictif';

/// Fausse feuille de partage : retient les textes confiés au système.
class FakeShareSheet implements ShareSheet {
  Object? error;

  final List<String> texts = <String>[];

  @override
  Future<void> shareText(String text, {Rect? origin}) async {
    texts.add(text);
    if (error != null) throw error!;
  }
}

/// Faux accès au cœur (bouchon) : le test décide de chaque réponse et on retient ce qui est parti.
class FakeShareGateway implements ShareGateway {
  /// Réponse de [sendBySms] ; par défaut, le SMS est parti.
  ShareResult Function()? answer;

  Object? error;

  /// Si posé, l'envoi attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Demandes parties : course, numéro et clé d'idempotence.
  final List<(String rideId, String phone, String key)> sent = <(String, String, String)>[];

  /// Réponse de [createLink] ; par défaut, le lien est créé.
  ShareResult Function()? linkAnswer;

  /// Demandes de lien sans SMS : course et clé d'idempotence.
  final List<(String rideId, String key)> links = <(String, String)>[];

  @override
  Future<ShareResult> createLink(String rideId, {required String idempotencyKey}) async {
    links.add((rideId, idempotencyKey));
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    if (error != null) throw error!;
    return linkAnswer?.call() ?? const ShareCreated(smsSent: false, url: linkUrl);
  }

  @override
  Future<ShareResult> sendBySms(
    String rideId, {
    required String recipientPhone,
    required String idempotencyKey,
  }) async {
    sent.add((rideId, recipientPhone, idempotencyKey));
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    if (error != null) throw error!;
    return answer?.call() ?? const ShareCreated(smsSent: true, url: linkUrl);
  }
}

const ValueKey<String> shareDoorKey = ValueKey<String>('tracking-share');
const ValueKey<String> bySmsKey = ValueKey<String>('share-by-sms');
const ValueKey<String> withAppKey = ValueKey<String>('share-with-app');
const ValueKey<String> phoneKey = ValueKey<String>('share-phone');
const ValueKey<String> sendKey = ValueKey<String>('share-send');
const ValueKey<String> backKey = ValueKey<String>('share-back');
const ValueKey<String> backToTrackingKey = ValueKey<String>('share-back-to-tracking');
const ValueKey<String> statusKey = ValueKey<String>('share-status');

/// Suivi d'une course au [status] donné, avec le faux accès au cœur du partage. 360 × 800 dp.
Future<ProviderContainer> pumpShareTracking(
  WidgetTester tester, {
  required FakeShareGateway gateway,
  FakeNetworkStatus? network,
  FakeShareSheet? sheet,
  TrackingBackend? backend,
  String status = 'ACCEPTEE',
  double textScale = 1,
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
      shareGatewayProvider.overrideWithValue(gateway),
      shareSheetProvider.overrideWithValue(sheet ?? FakeShareSheet()),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
    ],
  );
}

/// Touche [key] (en le rendant visible d'abord), puis laisse passer les images.
Future<void> tapKey(WidgetTester tester, Key key) async {
  final Finder finder = find.byKey(key);
  await tester.ensureVisible(finder);
  await tester.pump();
  await tester.tap(finder);
  await pumpFrames(tester);
}

/// Du suivi à l'écran du numéro, avec [phone] saisi.
Future<void> openNumber(WidgetTester tester, {String? phone = typedPhone}) async {
  await tapKey(tester, shareDoorKey);
  await tapKey(tester, bySmsKey);
  if (phone != null) {
    await tester.enterText(find.byKey(phoneKey), phone);
    await pumpFrames(tester);
  }
}

bool isActive(WidgetTester tester, Key key) =>
    tester
        .widget<TextButton>(
          find.descendant(of: find.byKey(key), matching: find.byType(TextButton)).first,
        )
        .onPressed !=
    null;

/// Texte de la ligne de raison.
String statusText(WidgetTester tester) => tester
    .widget<Text>(find.descendant(of: find.byKey(statusKey), matching: find.byType(Text)))
    .data!;
