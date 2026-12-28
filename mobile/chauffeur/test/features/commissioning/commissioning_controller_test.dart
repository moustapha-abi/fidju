import 'dart:async';

import 'package:chauffeur/features/commissioning/commissioning_controller.dart';
import 'package:chauffeur/features/commissioning/commissioning_store.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';

import 'commissioning_fakes.dart';

void main() {
  late MemorySecureStore memory;
  late FakeKeySource keys;

  setUp(() {
    memory = MemorySecureStore();
    keys = FakeKeySource(fakeKey(1));
  });

  Future<CommissioningController> start() => startedController(memory, keys);

  CommissioningController controllerOf(CommissioningController c) => c;
  CommissioningState stateOf(CommissioningController c) => c.state;
  CommissioningStore storeOf(CommissioningController c) => c.store;

  /// Mise en service complète : saisie, clé créée.
  Future<CommissioningController> commission() async {
    final CommissioningController container = await start();
    await controllerOf(container).submit(fakeClientId);
    expect(stateOf(container).phase, CommissioningPhase.keyCreated);
    return container;
  }

  group('premier lancement', () {
    test('rien d’enregistré : saisie de l’identifiant, aucune clé demandée au Keystore', () async {
      final CommissioningController c = await start();

      expect(stateOf(c).phase, CommissioningPhase.entry);
      expect(keys.reads, 0);
    });

    test('format refusé : rien n’est enregistré, le Keystore n’est pas sollicité', () async {
      final CommissioningController c = await start();
      final List<String> refused = <String>[
        'fidju-tablette-test',
        '00000000-0000-4000-8000-00000000de01',
        'fidju-tablette-00000000-0000-4000-8000-00000000DE01',
        'FIDJU-TABLETTE-00000000-0000-4000-8000-00000000de01',
        'fidju-tablette-00000000-0000-4000-8000-00000000de01 suite',
        'fidju-tablette-00000000-0000-4000-8000-00000000de0',
        'autre-00000000-0000-4000-8000-00000000de01',
        'https://exemple.test/fidju-tablette-00000000-0000-4000-8000-00000000de01',
        '-----BEGIN PUBLIC KEY-----',
        'fidju-tablette-',
      ];
      for (final String text in refused) {
        await controllerOf(c).submit(text);

        expect(stateOf(c).phase, CommissioningPhase.entry, reason: text);
        expect(stateOf(c).formatRefused, isTrue, reason: text);
        expect(stateOf(c).draft, text, reason: 'le texte collé est gardé pour être corrigé');
      }
      expect(memory.writes, 0);
      expect(keys.reads, 0);
    });

    test('la frappe efface le refus ; les espaces autour du texte collé sont ignorés', () async {
      final CommissioningController c = await start();
      await controllerOf(c).submit('mauvais');
      expect(stateOf(c).formatRefused, isTrue);

      controllerOf(c).editDraft('mauvais2');
      expect(stateOf(c).formatRefused, isFalse);

      await controllerOf(c).submit('  $fakeClientId \n');
      expect(stateOf(c).phase, CommissioningPhase.keyCreated);
      expect(stateOf(c).clientId, fakeClientId);
    });

    test('identifiant valide : clé créée, identifiant et empreinte verrouillés ensemble', () async {
      final CommissioningController c = await commission();

      expect(stateOf(c).key?.fingerprint, keys.current.fingerprint);
      final CommissioningRecord? record = await storeOf(c).read();
      expect(record?.clientId, fakeClientId);
      expect(record?.fingerprint, keys.current.fingerprint);
      expect(memory.writes, 1);
    });

    test('pendant la création, l’identifiant n’est pas encore verrouillé', () async {
      final CommissioningController c = await start();

      final Future<void> submitting = controllerOf(c).submit(fakeClientId);
      // Avant que la lecture du Keystore ne rende la main, rien n'est écrit.
      expect(stateOf(c).phase, CommissioningPhase.preparing);
      expect(memory.writes, 0);

      await submitting;
      expect(stateOf(c).phase, CommissioningPhase.keyCreated);
    });

    test('clé impossible à créer : rien n’est verrouillé, réessayer puis modifier', () async {
      final CommissioningController c = await start();
      keys.failing = true;

      await controllerOf(c).submit(fakeClientId);
      expect(stateOf(c).phase, CommissioningPhase.keyFailure);
      expect(memory.writes, 0);
      expect(await storeOf(c).read(), isNull);

      await controllerOf(c).retry();
      expect(stateOf(c).phase, CommissioningPhase.keyFailure);

      keys.failing = false;
      await controllerOf(c).retry();
      expect(stateOf(c).phase, CommissioningPhase.keyCreated);
      expect((await storeOf(c).read())?.clientId, fakeClientId);
    });

    test('« Modifier l’identifiant » après un échec : retour à la saisie, texte gardé, rien de verrouillé', () async {
      final CommissioningController c = await start();
      keys.failing = true;
      await controllerOf(c).submit(fakeClientId);

      controllerOf(c).editId();

      expect(stateOf(c).phase, CommissioningPhase.entry);
      expect(stateOf(c).draft, fakeClientId);
      expect(memory.writes, 0);
    });

    test('écriture impossible dans le stockage : l’identifiant n’est pas verrouillé, échec affiché', () async {
      final CommissioningController c = await start();
      memory.failWrites = true;

      await controllerOf(c).submit(fakeClientId);

      expect(stateOf(c).phase, CommissioningPhase.keyFailure);
      expect(await storeOf(c).read(), isNull);
    });

    test('« Aller à la connexion » ouvre l’app avec l’identifiant verrouillé et les adresses de la compilation', () async {
      final CommissioningController c = await commission();

      controllerOf(c).continueToLogin();

      expect(stateOf(c).phase, CommissioningPhase.ready);
      expect(stateOf(c).config?.clientId, fakeClientId);
      expect(stateOf(c).config?.keycloakOrigin.toString(), 'https://keycloak.exemple.test');
      expect(stateOf(c).config?.redirectUri.toString(), 'sn.fidju.chauffeur:/retour-test');
    });
  });

  group('identifiant verrouillé', () {
    test('plus aucune saisie possible : submit et editId sont sans effet', () async {
      final CommissioningController c = await commission();

      await controllerOf(c).submit(otherFakeClientId);
      controllerOf(c).editId();
      controllerOf(c).editDraft(otherFakeClientId);

      expect(stateOf(c).phase, CommissioningPhase.keyCreated);
      expect((await storeOf(c).read())?.clientId, fakeClientId);
      expect(memory.writes, 1);
    });

    test('redémarrage : même clé, aucun écran de mise en service, connexion directe', () async {
      await commission();
      // Nouveau conteneur : l'app est relancée, le stockage et le Keystore sont conservés.
      final CommissioningController restarted = await start();

      expect(stateOf(restarted).phase, CommissioningPhase.ready);
      expect(stateOf(restarted).config?.clientId, fakeClientId);
      expect(memory.writes, 1, reason: 'rien n’est réécrit au redémarrage');
    });

    test('au redémarrage, la saisie ne peut pas être rouverte pour changer l’identifiant', () async {
      await commission();
      final CommissioningController restarted = await start();

      await controllerOf(restarted).submit(otherFakeClientId);

      expect(stateOf(restarted).phase, CommissioningPhase.ready);
      expect(stateOf(restarted).config?.clientId, fakeClientId);
    });

    test('enregistrement illisible : l’app ne démarre pas et rien n’est réécrit', () async {
      memory.values['recette.mise_en_service'] = 'illisible';
      final CommissioningController c = await start();

      expect(stateOf(c).phase, CommissioningPhase.unreadable);
      expect(memory.writes, 0);
      expect(memory.values['recette.mise_en_service'], 'illisible');
    });

    test('lecture du stockage en panne : l’app ne démarre pas, sans afficher de saisie', () async {
      memory.failReads = true;
      final CommissioningController c = await start();

      expect(stateOf(c).phase, CommissioningPhase.unreadable);
    });
  });

  group('clé remplacée', () {
    test('clé du Keystore différente à chaque démarrage : « Clé remplacée » avant la connexion', () async {
      await commission();
      keys.current = fakeKey(2);

      final CommissioningController first = await start();
      expect(stateOf(first).phase, CommissioningPhase.keyReplaced);
      expect(stateOf(first).key?.fingerprint, keys.current.fingerprint);
      expect(stateOf(first).clientId, fakeClientId);

      // Redémarrage suivant : le message est conservé tant qu'aucune connexion n'a réussi.
      final CommissioningController second = await start();
      expect(stateOf(second).phase, CommissioningPhase.keyReplaced);
    });

    test('« Aller à la connexion » ouvre l’app, et le message persiste au redémarrage', () async {
      await commission();
      keys.current = fakeKey(2);
      final CommissioningController c = await start();

      controllerOf(c).continueToLogin();
      expect(stateOf(c).phase, CommissioningPhase.ready);

      final CommissioningController restarted = await start();
      expect(stateOf(restarted).phase, CommissioningPhase.keyReplaced);
    });

    test('première connexion réussie : la nouvelle empreinte est enregistrée, l’alerte prend fin', () async {
      await commission();
      keys.current = fakeKey(2);
      final CommissioningController c = await start();
      controllerOf(c).continueToLogin();

      await controllerOf(c).onSignedIn();

      final CommissioningRecord? record = await storeOf(c).read();
      expect(record?.fingerprint, fakeKey(2).fingerprint);
      expect(record?.clientId, fakeClientId, reason: 'l’identifiant reste celui qui est verrouillé');
      final CommissioningController restarted = await start();
      expect(stateOf(restarted).phase, CommissioningPhase.ready);
    });

    test('connexion réussie sans changement de clé : aucune écriture', () async {
      final CommissioningController c = await commission();
      controllerOf(c).continueToLogin();
      final int before = memory.writes;

      await controllerOf(c).onSignedIn();

      expect(memory.writes, before);
    });

    test('Keystore en panne au démarrage : pas de blocage, la connexion tente sa chance', () async {
      await commission();
      keys.failing = true;
      final CommissioningController c = await start();

      expect(stateOf(c).phase, CommissioningPhase.ready);
    });

    test('onSignedIn ne lève jamais : panne du Keystore ou du stockage', () async {
      final CommissioningController c = await commission();
      keys.failing = true;
      await controllerOf(c).onSignedIn();
      keys.failing = false;
      memory.failReads = true;
      await controllerOf(c).onSignedIn();
    });
  });

  group('rien dans les journaux', () {
    test('une mise en service complète n’imprime ni identifiant, ni empreinte, ni clé', () async {
      final List<String> printed = <String>[];
      final DebugPrintCallback previous = debugPrint;
      debugPrint = (String? message, {int? wrapWidth}) => printed.add(message ?? '');
      addTearDown(() => debugPrint = previous);

      await runZoned(
        () async {
          final CommissioningController c = await commission();
          controllerOf(c).continueToLogin();
          await controllerOf(c).onSignedIn();
          printed.add(stateOf(c).toString());
          printed.add((await storeOf(c).read()).toString());
          keys.current = fakeKey(2);
          final CommissioningController replaced = await start();
          printed.add(stateOf(replaced).toString());
        },
        zoneSpecification: ZoneSpecification(print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line)),
      );

      final String all = printed.join('\n');
      expect(all, isNot(contains('fidju-tablette')));
      expect(all, isNot(contains(fakeKey(1).fingerprint)));
      expect(all, isNot(contains(fakeKey(2).fingerprint)));
      expect(all, isNot(contains('BEGIN PUBLIC KEY')));
    });
  });
}
