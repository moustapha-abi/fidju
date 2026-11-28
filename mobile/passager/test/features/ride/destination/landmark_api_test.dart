import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_api.dart';

import 'support.dart';

void main() {
  test('l\'opération est celle du contrat, sans compte', () {
    expect(ApiOperation.listLandmarks.operationId, 'listLandmarks');
    expect(ApiOperation.listLandmarks.method, 'GET');
  });

  test('pagination par curseur jusqu\'à la dernière page, sans en-tête Authorization', () async {
    final List<Landmark> all = sampleLandmarks;
    final FakeApiClient client = FakeApiClient((RecordedCall call) async {
      final String? cursor = call.query?['cursor'];
      return switch (cursor) {
        null => page(all.sublist(0, 3), next: 'c1'),
        'c1' => page(all.sublist(3, 6), next: 'c2'),
        'c2' => page(all.sublist(6)),
        _ => throw StateError('curseur inattendu $cursor'),
      };
    });

    final List<Landmark> result = await LandmarkApi(client).listAll();

    expect(result.map((Landmark l) => l.id), all.map((Landmark l) => l.id));
    expect(client.calls, hasLength(3));
    expect(client.calls.map((RecordedCall c) => c.query?['cursor']), <String?>[null, 'c1', 'c2']);
    for (final RecordedCall call in client.calls) {
      expect(call.path, '/api/v1/places/landmarks');
      expect(call.authenticated, isFalse, reason: 'listLandmarks part sans jeton');
      expect(call.query?['limit'], '100');
    }
  });

  test('une seule page quand nextCursor est nul', () async {
    final FakeApiClient client = clientReturning(sampleLandmarks);
    expect(await LandmarkApi(client).listAll(), hasLength(sampleLandmarks.length));
    expect(client.calls, hasLength(1));
  });

  test('un repère reçu deux fois n\'est gardé qu\'une fois', () async {
    final FakeApiClient client = clientReturning(<Landmark>[
      sampleLandmarks.first,
      sampleLandmarks.first,
    ]);
    expect(await LandmarkApi(client).listAll(), hasLength(1));
  });

  test('un curseur répété (boucle) est refusé', () async {
    final FakeApiClient client = FakeApiClient(
      (RecordedCall call) async => page(<Landmark>[], next: 'meme'),
    );
    await expectLater(LandmarkApi(client).listAll(), throwsFormatException);
    expect(client.calls, hasLength(2));
  });

  test('une réponse qui ne respecte pas le contrat est refusée', () async {
    final FakeApiClient client = FakeApiClient(
      (RecordedCall call) async => const ApiResponse(
        status: 200,
        headers: <String, String>{},
        json: <String, Object?>{
          'items': <Object?>[
            <String, Object?>{'id': 'x', 'name': 'Sans point'},
          ],
          'nextCursor': null,
        },
      ),
    );
    await expectLater(LandmarkApi(client).listAll(), throwsFormatException);
  });

  test('les erreurs réseau et du cœur remontent telles quelles', () async {
    await expectLater(LandmarkApi(offlineClient()).listAll(), throwsA(isA<NetworkUnavailable>()));
    final FakeApiClient limited = FakeApiClient(
      (RecordedCall call) async => throw const ApiProblem(status: 429),
    );
    await expectLater(LandmarkApi(limited).listAll(), throwsA(isA<ApiProblem>()));
  });
}
