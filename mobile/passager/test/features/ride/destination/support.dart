import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/destination_providers.dart';
import 'package:passager/features/ride/destination/destination_screen.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_api.dart';
import 'package:passager/features/ride/destination/landmark_store.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../departure/support.dart';

/// Repère de test.
Landmark landmark(String name, {String? neighborhood, String? id, double lat = 12.58}) => Landmark(
  id: id ?? 'id-${name.hashCode}',
  name: name,
  neighborhood: neighborhood,
  point: GeoPoint(lat: lat, lng: -16.27),
);

/// Liste de test : accents, quartier présent ou absent.
final List<Landmark> sampleLandmarks = <Landmark>[
  landmark('Marché Saint-Maur', neighborhood: 'Kandé', id: 'marche-saint-maur'),
  landmark('Gare routière', neighborhood: 'Escale', id: 'gare'),
  landmark('Hôpital régional', neighborhood: 'Néma', id: 'hopital'),
  landmark('Port de Ziguinchor', neighborhood: 'Escale', id: 'port'),
  landmark('Marché de Boucotte', neighborhood: 'Boucotte', id: 'marche-boucotte'),
  landmark('Église de Santhiaba', neighborhood: 'Santhiaba', id: 'eglise'),
  landmark('Maison des jeunes', id: 'maison'),
  landmark('Université Assane Seck', neighborhood: 'Diabir', id: 'universite'),
];

/// Réponse JSON d'une page du contrat.
ApiResponse page(List<Landmark> items, {String? next}) => ApiResponse(
  status: 200,
  headers: const <String, String>{},
  json: <String, Object?>{
    'items': items.map((Landmark l) => l.toJson()).toList(),
    'nextCursor': next,
  },
);

/// Un appel reçu par le faux client.
class RecordedCall {
  RecordedCall(this.path, this.query, this.authenticated);
  final String path;
  final Map<String, String>? query;
  final bool authenticated;
}

/// Faux client d'API : enregistre les appels et échoue sur toute opération autre
/// que `listLandmarks` (donc, en particulier, sur `searchPlaces`).
class FakeApiClient extends ApiClient {
  FakeApiClient(this.handler)
    : super(config: ApiConfig(baseUrl: Uri.parse('https://api.test'), debug: false));

  final Future<ApiResponse> Function(RecordedCall call) handler;
  final List<RecordedCall> calls = <RecordedCall>[];

  @override
  Future<ApiResponse> get(
    String path, {
    Map<String, String>? query,
    Duration? timeout,
    bool authenticated = true,
  }) {
    final RecordedCall call = RecordedCall(path, query, authenticated);
    calls.add(call);
    if (path != ApiOperation.listLandmarks.path) {
      throw StateError('Appel interdit : $path');
    }
    return handler(call);
  }
}

/// Faux client qui rend toujours la même liste en une page.
FakeApiClient clientReturning(List<Landmark> items) =>
    FakeApiClient((RecordedCall call) async => page(items));

/// Faux client sans réseau.
FakeApiClient offlineClient() => FakeApiClient(
  (RecordedCall call) async => throw const NetworkUnavailable(NetworkFailure.unreachable),
);

/// Copie locale en mémoire.
class MemoryStore implements LandmarkStore {
  MemoryStore([this.stored]);
  StoredLandmarks? stored;
  int writes = 0;

  @override
  Future<StoredLandmarks?> read() async => stored;

  @override
  Future<void> write(StoredLandmarks value) async {
    writes++;
    stored = value;
  }
}

/// Cadre de capture de l'écran entier (golden tests).
const ValueKey<String> captureFrameKey = ValueKey<String>('capture');

final DateTime fixedNow = DateTime.utc(2026, 11, 22, 9);

/// Surcharges de providers : client, copie et horloge, plus la position du
/// téléphone (accordée par défaut), la carte (double) et le navigateur simulés.
List<Override> overridesFor(
  FakeApiClient client, {
  LandmarkStore? store,
  DateTime Function()? clock,
  FakeLocationReader? reader,
  MapDouble? map,
  OpenedLinks? links,
}) => <Override>[
  landmarkApiProvider.overrideWithValue(LandmarkApi(client)),
  landmarkStoreProvider.overrideWithValue(store ?? MemoryStore()),
  landmarkClockProvider.overrideWithValue(clock ?? () => fixedNow),
  ...departureOverrides(reader: reader, map: map, links: links),
];

/// Téléphone passager 390 × 844.
void usePhoneSurface(WidgetTester tester, {double height = 844}) {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = Size(390, height);
  addTearDown(tester.view.reset);
}

/// Monte l'écran dans l'application de test, au thème de la charte.
Future<ProviderContainer> pumpDestination(
  WidgetTester tester, {
  required List<Override> overrides,
  double textScale = 1,
  bool settle = true,
  double height = 844,
}) async {
  usePhoneSurface(tester, height: height);
  final ProviderContainer container = ProviderContainer(overrides: overrides);
  addTearDown(container.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: container,
      child: MaterialApp(
        theme: FidjuTheme.light(),
        locale: const Locale('fr'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        builder: (BuildContext context, Widget? child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: child!,
        ),
        home: const RepaintBoundary(key: captureFrameKey, child: DestinationScreen()),
      ),
    ),
  );
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump();
  }
  return container;
}
