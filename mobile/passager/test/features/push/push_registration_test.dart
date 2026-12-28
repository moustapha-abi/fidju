import 'dart:async';
import 'dart:convert';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:passager/features/push/push_token_source.dart';

import '../../support/auth_fakes.dart';
import '../../support/session_rig.dart';
import 'push_fakes.dart';

String _keyOf(http.Request request) => request.headers['Idempotency-Key']!;
String _tokenOf(http.Request request) =>
    (jsonDecode(request.body) as Map<String, Object?>)['pushToken']! as String;

SessionGrant _grant() => SessionGrant(
  accessToken: fakeJwt(testUserId),
  refreshToken: 'renouvellement',
  expiresIn: 300,
  refreshExpiresIn: 1800,
);

void main() {
  final TestWidgetsFlutterBinding binding = TestWidgetsFlutterBinding.ensureInitialized();

  PushRig newRig({
    bool signedIn = true,
    PushTokenSource? source,
    Duration refreshLeft = const Duration(days: 20),
  }) {
    final PushRig push = PushRig(signedIn: signedIn, source: source, refreshLeft: refreshLeft);
    addTearDown(push.dispose);
    return push;
  }

  group('enregistrement', () {
    test('après une connexion : un PUT du contrat, et l’autorisation demandée une fois', () async {
      final PushRig push = newRig(signedIn: false);
      await push.start();
      expect(push.core.calls, isEmpty);
      expect(push.source.permissionRequests, 0);

      await push.rig.controller.signIn(_grant());
      await settle();

      final http.Request put = push.core.calls.single;
      expect(put.method, 'PUT');
      expect(put.url.path, '/api/v1/notifications/devices/${push.ids.value}');
      expect(jsonDecode(put.body), <String, Object?>{
        'platform': 'ANDROID',
        'app': 'PASSENGER',
        'pushToken': firstToken,
      });
      expect(IdempotencyKey.isValid(_keyOf(put)), isTrue);
      expect(put.headers['Authorization'], startsWith('Bearer '));
      expect(push.source.permissionRequests, 1);
    });

    test('session retrouvée au démarrage : l’installation est enregistrée', () async {
      final PushRig push = newRig();
      await push.start();
      expect(push.core.puts, hasLength(1));
    });

    test('renouvellement du jeton push : nouveau PUT, nouvelle clé, même installation', () async {
      final PushRig push = newRig();
      await push.start();

      push.source.current = secondToken;
      push.source.refreshes.add(secondToken);
      await settle();

      expect(push.core.puts.map(_tokenOf), <String>[firstToken, secondToken]);
      expect(_keyOf(push.core.puts[1]), isNot(_keyOf(push.core.puts[0])));
      expect(push.core.puts[1].url.path, push.core.puts[0].url.path);
    });

    test('le même jeton annoncé de nouveau ne renvoie rien', () async {
      final PushRig push = newRig();
      await push.start();
      push.source.refreshes.add(firstToken);
      await settle();
      expect(push.core.puts, hasLength(1));
    });
  });

  group('réseau dégradé', () {
    test('après des coupures, le même envoi est rejoué avec la même clé', () async {
      final PushRig push = newRig();
      push.core.answers.addAll(<Object>[
        http.ClientException('coupé'),
        (503, 'UNAVAILABLE'),
        (409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'),
      ]);
      await push.start();
      await settle();

      expect(push.core.puts, hasLength(4));
      expect(push.core.puts.map(_keyOf).toSet(), hasLength(1));
      expect(push.core.puts.map((http.Request r) => r.url.path).toSet(), hasLength(1));
    });

    test('renvois bornés, repris au retour du réseau', () async {
      final PushRig push = newRig();
      push.core.offline = true;
      await push.start();
      await settle();
      final int bounded = push.core.puts.length;
      expect(bounded, 5);

      push.core.offline = false;
      push.rig.network.changes.add(true);
      await settle();

      expect(push.core.puts, hasLength(bounded + 1));
      expect(push.core.puts.map(_keyOf).toSet(), hasLength(1));
    });

    test('nouveau jeton pendant une coupure : envoi repris au retour du réseau', () async {
      final PushRig push = newRig();
      await push.start();

      push.core.offline = true;
      push.source.current = secondToken;
      push.source.refreshes.add(secondToken);
      await settle();
      final int bounded = push.core.puts.length;
      expect(bounded, 6);

      push.core.offline = false;
      push.rig.network.changes.add(true);
      await settle();

      expect(push.core.puts, hasLength(bounded + 1));
      expect(_tokenOf(push.core.puts.last), secondToken);
      expect(push.core.puts.skip(1).map(_keyOf).toSet(), hasLength(1));
    });

    test('renvois bornés, repris au retour au premier plan', () async {
      final PushRig push = newRig();
      push.core.offline = true;
      await push.start();
      await settle();
      final int bounded = push.core.puts.length;

      push.core.offline = false;
      await goToBackground(binding);
      await backToForeground(binding);
      await settle();

      expect(push.core.puts, hasLength(bounded + 1));
    });

    test('jeton pas encore disponible : repris', () async {
      final PushRig push = newRig();
      push.source.current = null;
      await push.start();
      expect(push.core.calls, isEmpty);

      push.source.current = firstToken;
      push.rig.network.changes.add(true);
      await settle();
      expect(push.core.puts, hasLength(1));
    });

    test('installation d’un autre compte : nouvel identifiant et nouvelle clé', () async {
      final PushRig push = newRig();
      push.core.answers.add((409, 'PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT'));
      await push.start();

      expect(push.core.puts, hasLength(2));
      expect(push.core.puts[1].url.path, isNot(push.core.puts[0].url.path));
      expect(_keyOf(push.core.puts[1]), isNot(_keyOf(push.core.puts[0])));
      expect(push.ids.renewals, 2);
    });

    test('refus définitif : ni renvoi ni reprise au retour du réseau', () async {
      final PushRig push = newRig();
      push.core.answers.add((400, 'VALIDATION_ERROR'));
      await push.start();
      push.rig.network.changes.add(true);
      await settle();
      expect(push.core.puts, hasLength(1));
    });
  });

  group('autorisation des notifications', () {
    Future<void> resume() async {
      await goToBackground(binding);
      await backToForeground(binding);
      await settle();
    }

    test('refusée à la demande : aucun PUT, aucun identifiant créé', () async {
      final PushRig push = newRig();
      push.source.answer = PushPermission.denied;
      await push.start();

      expect(push.source.permissionRequests, 1);
      expect(push.core.calls, isEmpty);
      expect(push.ids.value, isNull);
    });

    test('refusée : un nouveau jeton ne déclenche aucun PUT', () async {
      final PushRig push = newRig();
      push.source.permission = PushPermission.denied;
      push.prompts.asked = true;
      await push.start();

      push.source.current = secondToken;
      push.source.refreshes.add(secondToken);
      await settle();

      expect(push.core.puts, isEmpty);
      expect(push.ids.value, isNull);
    });

    test('déjà accordée : aucune demande, un PUT', () async {
      final PushRig push = newRig();
      push.source.permission = PushPermission.granted;
      await push.start();

      expect(push.source.permissionRequests, 0);
      expect(push.core.puts, hasLength(1));
    });

    test('Android, déjà demandée puis refusée : pas de nouvelle demande au démarrage', () async {
      final PushRig push = newRig();
      push.source.permission = PushPermission.denied;
      push.prompts.asked = true;
      await push.start();

      expect(push.source.permissionRequests, 0);
      expect(push.core.calls, isEmpty);
    });

    test('Android, jamais demandée (rapportée « refusée ») : demandée une fois', () async {
      final PushRig push = newRig();
      push.source.permission = PushPermission.denied;
      await push.start();

      expect(push.source.permissionRequests, 1);
      expect(push.prompts.asked, isTrue);
      expect(push.core.puts, hasLength(1));
    });

    test('iOS refusée : jamais redemandée', () async {
      final PushRig push = newRig();
      push.source.platform = PushPlatform.ios;
      push.source.permission = PushPermission.denied;
      await push.start();

      expect(push.source.permissionRequests, 0);
      expect(push.core.calls, isEmpty);
    });

    test('retirée puis rendue : DELETE au premier plan, puis PUT avec une nouvelle clé', () async {
      final PushRig push = newRig();
      await push.start();

      push.source.permission = PushPermission.denied;
      await resume();

      expect(push.core.deletes, hasLength(1));
      expect(
        push.core.deletes.single.url.path,
        '/api/v1/notifications/devices/${push.ids.value}',
      );

      await resume();
      expect(push.core.deletes, hasLength(1));

      push.source.permission = PushPermission.granted;
      await resume();

      expect(push.core.puts, hasLength(2));
      expect(_keyOf(push.core.puts[1]), isNot(_keyOf(push.core.puts[0])));
      expect(push.source.permissionRequests, 1);
    });

    test('retirée pendant un PUT en cours : DELETE après sa réussite', () async {
      final PushRig push = newRig();
      push.core.putGate = Completer<void>();
      await push.start();

      push.source.permission = PushPermission.denied;
      await resume();
      expect(push.core.deletes, isEmpty);

      push.core.putGate!.complete();
      await settle();

      expect(push.core.calls.map((http.Request r) => r.method), <String>['PUT', 'DELETE']);
    });

    test('rendue pendant un DELETE en cours : PUT après lui', () async {
      final PushRig push = newRig();
      await push.start();
      push.core.deleteGate = Completer<void>();
      push.source.permission = PushPermission.denied;
      await resume();

      push.source.permission = PushPermission.granted;
      await resume();
      expect(push.core.puts, hasLength(1));

      push.core.deleteGate!.complete();
      await settle();

      expect(push.core.calls.map((http.Request r) => r.method), <String>['PUT', 'DELETE', 'PUT']);
      expect(_keyOf(push.core.puts[1]), isNot(_keyOf(push.core.puts[0])));
    });

    test('plusieurs retours au premier plan pendant un envoi : un seul contrôle après', () async {
      final PushRig push = newRig();
      push.core.putGate = Completer<void>();
      await push.start();
      final int reads = push.source.permissionReads;

      await resume();
      await resume();
      await resume();
      expect(push.source.permissionReads, reads);

      push.core.putGate!.complete();
      await settle();

      expect(push.source.permissionReads, reads + 1);
      expect(push.core.calls, hasLength(1));
    });

    test('retirée app fermée : DELETE au démarrage', () async {
      final PushRig push = newRig();
      push.ids.value = IdempotencyKey.generate();
      push.prompts.asked = true;
      push.source.permission = PushPermission.denied;
      await push.start();

      expect(push.core.calls.map((http.Request r) => r.method), <String>['DELETE']);
    });

    test('DELETE du retrait sans réseau : rejoué avec la même clé', () async {
      final PushRig push = newRig();
      await push.start();
      push.core.answers.add(http.ClientException('coupé'));

      push.source.permission = PushPermission.denied;
      await resume();

      expect(push.core.deletes, hasLength(2));
      expect(_keyOf(push.core.deletes[1]), _keyOf(push.core.deletes[0]));
    });
  });

  group('fin de session', () {
    test('déconnexion : DELETE sous le jeton d’accès, avant son effacement', () async {
      final PushRig push = newRig();
      await push.start();
      bool? tokensPresentAtDelete;
      push.core.onCall = (http.Request request) {
        if (request.method == 'DELETE') tokensPresentAtDelete = push.rig.store.tokens != null;
      };

      await push.rig.controller.signOut();
      await settle();

      final http.Request delete = push.core.deletes.single;
      expect(delete.url.path, '/api/v1/notifications/devices/${push.ids.value}');
      expect(delete.headers['Authorization'], startsWith('Bearer '));
      expect(IdempotencyKey.isValid(_keyOf(delete)), isTrue);
      expect(tokensPresentAtDelete, isTrue);
      expect(push.rig.store.tokens, isNull);
      expect(push.source.deletions, 1);
      expect(push.core.puts, hasLength(1));
    });

    test('déconnexion sans réseau : elle aboutit et le jeton push est invalidé', () async {
      final PushRig push = newRig();
      await push.start();
      push.core.offline = true;

      await push.rig.controller.signOut();

      expect(push.rig.session, isA<SessionSignedOut>());
      expect(push.rig.store.tokens, isNull);
      expect(push.source.deletions, 1);
    });

    test('un PUT en cours se termine avant le DELETE et n’est pas rejoué', () async {
      final PushRig push = newRig();
      push.core.putGate = Completer<void>();
      await push.start();

      final Future<void> signingOut = push.rig.controller.signOut();
      await settle();
      expect(push.core.deletes, isEmpty);

      push.core.putGate!.complete();
      await signingOut;
      await settle();

      expect(push.core.calls.map((http.Request r) => r.method), <String>['PUT', 'DELETE']);
    });

    test('nouvelle connexion après une déconnexion : nouvel enregistrement', () async {
      final PushRig push = newRig();
      await push.start();
      await push.rig.controller.signOut();
      await push.rig.controller.signIn(_grant());
      await settle();
      expect(push.core.puts, hasLength(2));
    });

    // La déconnexion attend ici `sessionClosingTimeout` en temps réel.
    test('retrait abandonné à son délai : le jeton de la session suivante reste valide', () async {
      final PushRig push = newRig();
      await push.start();
      // Jeton d'accès expiré et renouvellement sans réponse : le DELETE reste en attente.
      push.rig.advance(const Duration(minutes: 5));
      final Completer<SessionGrant> renewal = Completer<SessionGrant>();
      push.rig.refresher.script.add(renewal);
      push.source.onDelete = () => push.source.current = secondToken;

      await push.rig.controller.signOut();
      await push.rig.controller.signIn(_grant());
      await settle();

      // Ancien jeton invalidé avant la lecture de celui de la nouvelle session.
      expect(push.source.deletions, 1);
      expect(push.core.puts.map(_tokenOf), <String>[firstToken, secondToken]);

      renewal.complete(push.rig.refresher.grant(1));
      await settle();

      expect(push.source.deletions, 1);
      expect(push.core.deletes, isEmpty);
    });

    test('session terminée par le cœur : aucun DELETE, plus aucun renvoi', () async {
      final PushRig push = newRig();
      push.core.offline = true;
      await push.start();

      await push.rig.controller.endBecause(SessionEndReason.accountDisabled);
      final int calls = push.core.calls.length;
      await settle();

      expect(push.core.deletes, isEmpty);
      expect(push.core.calls, hasLength(calls));
      expect(push.source.deletions, 1);
    });

    test('session expirée au démarrage : jeton push invalidé, aucun appel', () async {
      final PushRig push = newRig(refreshLeft: const Duration(days: -1));
      await push.start();

      expect(push.rig.session, isA<SessionExpired>());
      expect(push.source.deletions, 1);
      expect(push.core.calls, isEmpty);
    });
  });

  test('source inactive : aucun appel, aucun identifiant, connexion et déconnexion intactes', () async {
    final PushRig push = newRig(signedIn: false, source: const DisabledPushTokenSource());
    await push.start();
    await push.rig.controller.signIn(_grant());
    await settle();
    await push.rig.controller.signOut();

    expect(push.core.calls, isEmpty);
    expect(push.ids.value, isNull);
    expect(push.rig.session, isA<SessionSignedOut>());
  });

  test('ni jeton push ni identifiant d’installation dans les journaux, échecs compris', () async {
    final List<String> lines = <String>[];
    final DebugPrintCallback previous = debugPrint;
    debugPrint = (String? message, {int? wrapWidth}) => lines.add(message ?? '');
    addTearDown(() => debugPrint = previous);

    late String installationId;
    await runZoned(
      () async {
        final PushRig push = newRig();
        push.core.answers.addAll(<Object>[
          http.ClientException('coupé $firstToken'),
          (409, 'PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT'),
          (400, 'VALIDATION_ERROR'),
        ]);
        await push.start();
        push.source.tokenFailure = StateError('jeton $secondToken');
        push.source.refreshes.add(secondToken);
        await settle();
        push.core.offline = true;
        await push.rig.controller.signOut();
        installationId = push.ids.value!;
      },
      zoneSpecification: ZoneSpecification(
        print: (Zone self, ZoneDelegate parent, Zone zone, String line) => lines.add(line),
      ),
    );

    for (final String line in lines) {
      expect(line, isNot(contains(firstToken)));
      expect(line, isNot(contains(secondToken)));
      expect(line, isNot(contains(installationId)));
    }
  });
}
