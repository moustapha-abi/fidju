import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/core/api_providers.dart';
import 'package:passager/features/account/account_gateway.dart';
import 'package:passager/features/account/account_local_wipe.dart';

import '../../support/auth_fakes.dart';
import '../../support/session_rig.dart';

export '../../support/auth_fakes.dart';
export '../../support/session_rig.dart';

/// Autre compte fictif.
const String otherUserId = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

/// Numéro fictif de la maquette.
const String testPhone = '+221770000012';

const ValueKey<String> accountFrameKey = ValueKey<String>('capture');

/// Faux accès au cœur : le test décide de chaque réponse et on retient les clés parties.
class FakeAccountGateway implements AccountGateway {
  DeletionTerms termsAnswer = const DeletionTerms();

  /// Réponses successives ; la dernière reste. Par défaut, `202` sans délai.
  final List<DeletionResult> answers = <DeletionResult>[];

  /// Si posé, l'envoi attend ce signal.
  Completer<void>? gate;

  /// Effet du cœur pendant l'envoi (par exemple la fin de la session).
  Future<void> Function()? during;

  /// Clés d'idempotence des demandes parties.
  final List<String> keys = <String>[];

  int termsReads = 0;

  @override
  Future<String?> phoneNumber() async => testPhone;

  @override
  Future<DeletionTerms> terms() async {
    termsReads++;
    return termsAnswer;
  }

  @override
  Future<DeletionResult> requestDeletion({required String idempotencyKey}) async {
    keys.add(idempotencyKey);
    await during?.call();
    await gate?.future;
    if (answers.isEmpty) return const DeletionAccepted();
    return answers.length == 1 ? answers.first : answers.removeAt(0);
  }
}

/// Session réelle sur faux stockage et faux réseau, faux cœur de « Compte ».
class AccountRig {
  /// Avec [core], le vrai `ApiAccountGateway` parle à ce faux cœur ([gateway] ne sert pas).
  AccountRig({bool signedIn = true, Future<http.Response> Function(http.Request request)? core}) {
    session = SessionRig(
      signedIn: signedIn,
      extra: <Override>[
        // Cœur sans course : seule la reprise de la course ouverte passe par là.
        apiClientProvider.overrideWith(
          (Ref ref) => ApiClient(
            config: ApiConfig(baseUrl: Uri.parse('https://api.example.test')),
            httpClient: MockClient(
              core ??
                  (http.Request request) async => http.Response(
                    jsonEncode(<String, Object?>{'items': <Object?>[]}),
                    200,
                    headers: <String, String>{'content-type': 'application/json'},
                  ),
            ),
          ),
        ),
        if (core == null) accountGatewayProvider.overrideWithValue(gateway),
        accountLocalWipeProvider.overrideWithValue((String userId) async => wiped.add(userId)),
      ],
    );
  }

  final FakeAccountGateway gateway = FakeAccountGateway();

  /// Comptes dont les données locales ont été effacées.
  final List<String> wiped = <String>[];
  late final SessionRig session;

  ProviderContainer get container => session.container;
  MemoryTokenStore get store => session.store;
  FakeNetwork get network => session.network;

  void goOffline() {
    network.online = false;
    network.changes.add(false);
  }

  void goOnline() {
    network.online = true;
    network.changes.add(true);
  }

  /// La session prend fin sans action du passager.
  Future<void> endSession(SessionEndReason reason) => session.controller.endBecause(reason);
}

/// Quelques images, sans `pumpAndSettle` (l'anneau d'attente tourne sans fin).
Future<void> frames(WidgetTester tester, [int count = 8]) async {
  for (int i = 0; i < count; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

/// L'app entière à 360 × 800, sur [rig].
Future<void> pumpAccountApp(WidgetTester tester, AccountRig rig, {double textScale = 1}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  addTearDown(rig.session.dispose);
  tester.platformDispatcher.textScaleFactorTestValue = textScale;
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  await rig.session.loaded();
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: rig.container,
      child: const RepaintBoundary(key: accountFrameKey, child: PassagerApp()),
    ),
  );
  await frames(tester);
}

Finder byName(String name) => find.byKey(ValueKey<String>(name));

/// Touche l'élément de clé [name], rendu visible d'abord.
Future<void> tapName(WidgetTester tester, String name) async {
  await tester.ensureVisible(byName(name));
  await tester.pump();
  await tester.tap(byName(name));
  await frames(tester);
}

Future<void> openAccount(WidgetTester tester) => tapName(tester, 'account-open');

Future<void> openConfirmation(WidgetTester tester) async {
  await openAccount(tester);
  await tapName(tester, 'account-delete');
}

String openPath(AccountRig rig) =>
    rig.container.read(appRouterProvider).routerDelegate.currentConfiguration.last.matchedLocation;

bool isActive(WidgetTester tester, String name) =>
    tester
        .widget<TextButton>(find.descendant(of: byName(name), matching: find.byType(TextButton)))
        .onPressed !=
    null;
