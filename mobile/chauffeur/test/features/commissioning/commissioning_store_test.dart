import 'package:chauffeur/features/commissioning/commissioning_store.dart';
import 'package:flutter_test/flutter_test.dart';

import 'commissioning_fakes.dart';

void main() {
  final String fingerprint = fakeKey(1).fingerprint;
  final String otherFingerprint = fakeKey(2).fingerprint;

  late MemorySecureStore memory;
  late CommissioningStore store;

  setUp(() {
    memory = MemorySecureStore();
    store = CommissioningStore(memory);
  });

  test('rien n’est enregistré au départ', () async {
    expect(await store.read(), isNull);
  });

  test('l’identifiant et l’empreinte sont verrouillés ensemble, en une seule écriture', () async {
    await store.lock(clientId: fakeClientId, fingerprint: fingerprint);

    expect(memory.writes, 1);
    final CommissioningRecord? record = await store.read();
    expect(record?.clientId, fakeClientId);
    expect(record?.fingerprint, fingerprint);
  });

  test('l’identifiant verrouillé ne se réécrit par aucun chemin', () async {
    await store.lock(clientId: fakeClientId, fingerprint: fingerprint);

    await expectLater(
      store.lock(clientId: otherFakeClientId, fingerprint: otherFingerprint),
      throwsA(isA<CommissioningLockedException>()),
    );
    expect(memory.writes, 1, reason: 'le refus n’écrit rien');
    expect((await store.read())?.clientId, fakeClientId);
  });

  test('remplacer l’empreinte garde l’identifiant', () async {
    await store.lock(clientId: fakeClientId, fingerprint: fingerprint);
    await store.replaceFingerprint(otherFingerprint);

    final CommissioningRecord? record = await store.read();
    expect(record?.clientId, fakeClientId);
    expect(record?.fingerprint, otherFingerprint);
  });

  test('remplacer l’empreinte sans mise en service est refusé', () async {
    await expectLater(store.replaceFingerprint(fingerprint), throwsA(isA<CommissioningStoreException>()));
    expect(memory.writes, 0);
  });

  test('format de l’identifiant et de l’empreinte contrôlé avant l’écriture', () async {
    for (final String id in <String>[
      'fidju-tablette-test',
      '00000000-0000-4000-8000-00000000de01',
      'FIDJU-TABLETTE-00000000-0000-4000-8000-00000000de01',
      'fidju-tablette-00000000-0000-4000-8000-00000000DE01',
      ' $fakeClientId',
      '$fakeClientId\n',
      '',
    ]) {
      await expectLater(store.lock(clientId: id, fingerprint: fingerprint), throwsArgumentError, reason: id);
    }
    await expectLater(store.lock(clientId: fakeClientId, fingerprint: 'abc'), throwsArgumentError);
    await expectLater(store.lock(clientId: fakeClientId, fingerprint: fingerprint.toUpperCase()), throwsArgumentError);
    expect(memory.writes, 0);
  });

  test('un enregistrement illisible n’est jamais pris pour une absence, ni réécrit', () async {
    for (final String raw in <String>['pas du json', '[]', '{"clientId":"x","fingerprint":"y"}', '{}']) {
      memory.values['recette.mise_en_service'] = raw;

      await expectLater(store.read(), throwsA(isA<CommissioningStoreException>()), reason: raw);
      await expectLater(
        store.lock(clientId: otherFakeClientId, fingerprint: otherFingerprint),
        throwsA(isA<CommissioningStoreException>()),
        reason: raw,
      );
      expect(memory.values['recette.mise_en_service'], raw);
    }
  });

  test('l’enregistrement et les erreurs ne reprennent ni identifiant ni empreinte', () async {
    await store.lock(clientId: fakeClientId, fingerprint: fingerprint);
    final CommissioningRecord record = (await store.read())!;

    expect(record.toString(), isNot(contains('fidju')));
    expect(record.toString(), isNot(contains(fingerprint)));
    try {
      await store.lock(clientId: otherFakeClientId, fingerprint: otherFingerprint);
      fail('doit échouer');
    } on CommissioningLockedException catch (error) {
      expect(error.toString(), isNot(contains('fidju')));
    }
    try {
      await store.lock(clientId: 'fidju-tablette-secret', fingerprint: fingerprint);
      fail('doit échouer');
    } on ArgumentError catch (error) {
      expect(error.toString(), isNot(contains('secret')));
    }
  });
}
