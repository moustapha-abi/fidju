import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/session_opening.dart';

import '../support/auth_fakes.dart' show fakeJwt, testUserId;
import '../support/session_rig.dart';

/// Renouvellement de la session à l'ouverture de l'app et au retour au premier plan
/// (L1-ACC-01, ADR 0086). Vrai `SessionController`, faux renouvellement, faux stockage, faux
/// réseau et horloge injectée ; le routeur n'y est pour rien (voir `session_end_login_test.dart`).
void main() {
  final TestWidgetsFlutterBinding binding = TestWidgetsFlutterBinding.ensureInitialized();

  /// Monte le renouvellement à l'ouverture, laisse lire la session, puis laisse partir
  /// ce qui doit partir.
  Future<SessionRig> open({
    bool signedIn = true,
    Duration accessLeft = const Duration(minutes: 4),
    Duration refreshLeft = const Duration(days: 20),
    List<Object> script = const <Object>[],
  }) async {
    final SessionRig rig = SessionRig(
      signedIn: signedIn,
      accessLeft: accessLeft,
      refreshLeft: refreshLeft,
    );
    addTearDown(rig.dispose);
    rig.refresher.script.addAll(script);
    rig.container.read(sessionOpeningProvider);
    await rig.loaded();
    await pumpEventQueue();
    return rig;
  }

  group('jeton d\'accès expiré', () {
    test('à l\'ouverture : un seul renouvellement, même si un appel au cœur part en même temps', () async {
      final Completer<SessionGrant> gate = Completer<SessionGrant>();
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[gate],
      );
      expect(rig.refresher.calls, 1);

      // Un appel au cœur arrive pendant le renouvellement de l'ouverture.
      final Future<String?> request = rig.controller.accessToken();
      await pumpEventQueue();
      gate.complete(rig.refresher.grant(1));

      expect(await request, isNotNull);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.store.tokens!.refreshToken, 'renouvellement-1');
    });

    for (final bool requestFirst in <bool>[true, false]) {
      test(
        'au retour au premier plan : un seul renouvellement, '
        '${requestFirst ? 'l\'appel au cœur est parti avant' : 'le retour est avant l\'appel'}',
        () async {
          final SessionRig rig = await open();
          expect(rig.refresher.calls, 0);

          await goToBackground(binding);
          rig.advance(const Duration(minutes: 10));
          final Completer<SessionGrant> gate = Completer<SessionGrant>();
          rig.refresher.script.add(gate);

          Future<String?>? request;
          if (requestFirst) request = rig.controller.accessToken();
          await backToForeground(binding);
          await pumpEventQueue();
          if (!requestFirst) request = rig.controller.accessToken();
          await pumpEventQueue();
          expect(rig.refresher.calls, 1);

          gate.complete(rig.refresher.grant(1));
          expect(await request, isNotNull);
          await pumpEventQueue();
          expect(rig.refresher.calls, 1);
          expect(rig.store.tokens!.refreshToken, 'renouvellement-1');
        },
      );
    }

    test('le retour au premier plan pendant un renouvellement n\'en lance pas un second', () async {
      final Completer<SessionGrant> gate = Completer<SessionGrant>();
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[gate],
      );

      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      gate.complete(rig.refresher.grant(1));
      await pumpEventQueue();

      expect(rig.refresher.calls, 1);
    });
  });

  group('jeton d\'accès encore valable', () {
    test('aucun renouvellement inutile, ni à l\'ouverture ni aux retours au premier plan', () async {
      final SessionRig rig = await open(accessLeft: const Duration(minutes: 4));

      for (int i = 0; i < 3; i++) {
        await goToBackground(binding);
        rig.advance(const Duration(seconds: 30));
        await backToForeground(binding);
        await pumpEventQueue();
      }

      expect(rig.refresher.calls, 0);
      expect(rig.network.listened, isFalse);
      expect(rig.session, isA<SessionSignedIn>());
    });

    test('la marge de 60 secondes : 61 s restantes, rien ; 59 s restantes, renouvelé', () async {
      final SessionRig fresh = await open(accessLeft: const Duration(seconds: 61));
      expect(fresh.refresher.calls, 0);

      final SessionRig expiring = await open(accessLeft: const Duration(seconds: 59));
      expect(expiring.refresher.calls, 1);
    });

    test('le renouvellement d\'une session ouverte ne relance pas un autre renouvellement', () async {
      final SessionRig rig = await open(accessLeft: const Duration(seconds: -10));
      expect(rig.refresher.calls, 1);

      await pumpEventQueue();

      // La session republiée par le renouvellement n'est pas une nouvelle ouverture.
      expect(rig.refresher.calls, 1);
    });
  });

  group('panne passagère', () {
    final List<Object> failures = <Object>[
      const NetworkUnavailable(NetworkFailure.unreachable),
      const NetworkUnavailable(NetworkFailure.timeout),
      const TokenRefreshUnavailable(),
      TimeoutException('lent'),
    ];

    for (final Object failure in failures) {
      test('${failure.runtimeType} : session gardée, rien d\'affiché, renouvelée au retour du réseau', () async {
        final SessionRig rig = await open(
          accessLeft: const Duration(seconds: -10),
          script: <Object>[failure],
        );

        expect(rig.refresher.calls, 1);
        expect(rig.session, isA<SessionSignedIn>());
        expect(rig.store.tokens!.refreshToken, 'renouvellement-0');
        // Le réseau n'est écouté qu'après la panne.
        expect(rig.network.listened, isTrue);

        // Une perte du réseau ne relance rien ; son retour, une seule fois.
        rig.network.changes.add(false);
        await pumpEventQueue();
        expect(rig.refresher.calls, 1);
        rig.network.changes.add(true);
        await pumpEventQueue();
        expect(rig.refresher.calls, 2);
        expect(rig.session, isA<SessionSignedIn>());
        expect(rig.store.tokens!.refreshToken, 'renouvellement-2');
        expect(rig.network.listened, isFalse);

        rig.network.changes.add(true);
        await pumpEventQueue();
        expect(rig.refresher.calls, 2);
      });
    }

    test('une panne qui dure : chaque retour du réseau relance une fois', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[
          const NetworkUnavailable(NetworkFailure.unreachable),
          const TokenRefreshUnavailable(),
        ],
      );
      expect(rig.refresher.calls, 1);

      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 2);
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.network.listened, isTrue);

      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 3);
      expect(rig.network.listened, isFalse);
    });

    test('l\'ouverture suivante réessaie sans attendre le réseau', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
      );
      expect(rig.refresher.calls, 1);

      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.refresher.calls, 2);
      expect(rig.store.tokens!.refreshToken, 'renouvellement-2');
      // Renouvelée : plus rien n'attend le réseau.
      expect(rig.network.listened, isFalse);
    });

    test('jeton qui expire dans moins de 60 s et renouvellement en panne : session gardée', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: 30),
        script: <Object>[const TokenRefreshUnavailable()],
      );

      expect(rig.refresher.calls, 1);
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.store.tokens, isNotNull);
    });
  });

  group('fin de session', () {
    test('refus de Keycloak : la session est terminée, rien n\'est réessayé', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[const TokenRefreshRejected()],
      );

      expect(rig.session, const SessionExpired(SessionEndReason.refreshRejected));
      expect(rig.store.tokens, isNull);
      expect(rig.network.listened, isFalse);

      rig.network.changes.add(true);
      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
    });

    test('jeton de renouvellement échu au démarrage : session terminée, aucun appel', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        refreshLeft: const Duration(seconds: -1),
      );

      expect(rig.session, const SessionExpired(SessionEndReason.refreshExpired));
      expect(rig.refresher.calls, 0);
      expect(rig.network.listened, isFalse);
    });

    test('jeton de renouvellement échu pendant l\'usage : fin de session au retour au premier plan', () async {
      final SessionRig rig = await open(refreshLeft: const Duration(days: 20));

      await goToBackground(binding);
      rig.advance(const Duration(days: 31));
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.session, const SessionExpired(SessionEndReason.refreshExpired));
      expect(rig.refresher.calls, 0);
    });

    test('déconnexion volontaire ou première installation : aucun renouvellement', () async {
      final SessionRig first = await open(signedIn: false);
      expect(first.session, isA<SessionSignedOut>());

      final SessionRig rig = await open(accessLeft: const Duration(minutes: 4));
      await rig.controller.signOut();
      await goToBackground(binding);
      rig.advance(const Duration(minutes: 10));
      await backToForeground(binding);
      await pumpEventQueue();

      expect(first.refresher.calls, 0);
      expect(rig.refresher.calls, 0);
      expect(rig.session, isA<SessionSignedOut>());
    });

    test('la session fermée pendant l\'attente du réseau : l\'attente cesse', () async {
      final SessionRig rig = await open(
        accessLeft: const Duration(seconds: -10),
        script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
      );
      expect(rig.network.listened, isTrue);

      await rig.controller.signOut();
      await pumpEventQueue();

      expect(rig.network.listened, isFalse);
      rig.network.changes.add(true);
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
    });

    test('compte désactivé : aucun renouvellement ensuite', () async {
      final SessionRig rig = await open();

      await rig.controller.endBecause(SessionEndReason.accountDisabled);
      await goToBackground(binding);
      await backToForeground(binding);
      await pumpEventQueue();

      expect(rig.session, const SessionExpired(SessionEndReason.accountDisabled));
      expect(rig.refresher.calls, 0);
    });
  });

  group('reconnexion', () {
    test('une session ouverte par la connexion : renouvelée seulement si son jeton expire', () async {
      final SessionRig rig = await open(signedIn: false);
      expect(rig.refresher.calls, 0);

      // Jeton d'accès tout neuf : rien à renouveler.
      await rig.controller.signIn(rig.refresher.grant(9));
      await pumpEventQueue();
      expect(rig.session, isA<SessionSignedIn>());
      expect(rig.refresher.calls, 0);

      // Une seconde session dont le jeton expire dans moins de 60 s : renouvelée dès l'ouverture.
      await rig.controller.signOut();
      await rig.controller.signIn(
        SessionGrant(
          accessToken: fakeJwt(testUserId),
          refreshToken: 'renouvellement-9',
          expiresIn: 30,
          refreshExpiresIn: 2592000,
        ),
      );
      await pumpEventQueue();
      expect(rig.refresher.calls, 1);
      expect(rig.session, isA<SessionSignedIn>());
    });
  });

  group('journal', () {
    test('ni jeton ni identifiant n\'est écrit nulle part, en succès comme en panne', () async {
      final List<String> printed = <String>[];
      await runZoned(
        () async {
          await open(accessLeft: const Duration(seconds: -10));
          final SessionRig down = await open(
            accessLeft: const Duration(seconds: -10),
            script: <Object>[const NetworkUnavailable(NetworkFailure.unreachable)],
          );
          down.network.changes.add(true);
          await pumpEventQueue();
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
        ),
      );

      expect(printed.where((String l) => l.contains('renouvellement-')), isEmpty);
      expect(printed.where((String l) => l.contains(testUserId)), isEmpty);
    });
  });
}
