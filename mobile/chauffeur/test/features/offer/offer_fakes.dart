import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/offer/offer_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

/// Instant fixe de la proposition : 09:05:05 UTC.
final DateTime demoNow = DateTime.utc(2026, 12, 5, 9, 5, 5);

/// Délai de réponse des données fictives (jamais une règle : la valeur réelle est un
/// paramètre d'administration).
const Duration demoWindow = Duration(seconds: 30);

const String demoOfferId = '0192b6f5-9999-7000-8000-000000000009';
const String demoRideId = '0192b6f0-7777-7000-8000-000000000007';

/// `DispatchOffer` fictif tel que le cœur le sert : Boucotte vers le marché Saint-Maur.
Map<String, Object?> offerJson({
  String status = 'PENDING',
  Object? dropoff = _defaultDropoff,
  Object? announcedPriceXof = 500,
  Object? amountDueXof,
  Object? paymentMethod = 'WAVE',
  Object? pickupEtaSeconds = 240,
  Object? pickupDistanceMeters = 1200,
  Map<String, Object?> extra = const <String, Object?>{},
}) => <String, Object?>{
  'id': demoOfferId,
  'rideId': demoRideId,
  'status': status,
  'attempt': 1,
  'pickup': <String, Object?>{
    'point': <String, Object?>{'lat': 12.56, 'lng': -16.27},
    'label': 'Boucotte, près de la pharmacie',
    'landmarkId': null,
  },
  'dropoff': identical(dropoff, _defaultDropoff)
      ? <String, Object?>{
          'point': <String, Object?>{'lat': 12.575, 'lng': -16.28},
          'label': 'Marché Saint-Maur',
          'landmarkId': null,
        }
      : dropoff,
  'announcedPriceXof': announcedPriceXof,
  'amountDueXof': amountDueXof,
  'paymentMethod': paymentMethod,
  'pickupEtaSeconds': pickupEtaSeconds,
  'pickupDistanceMeters': pickupDistanceMeters,
  'offeredAt': demoNow.toIso8601String(),
  'expiresAt': demoNow.add(demoWindow).toIso8601String(),
  ...extra,
};

const Object _defaultDropoff = Object();

DispatchOffer demoOffer({Map<String, Object?> extra = const <String, Object?>{}}) =>
    DispatchOffer.tryParse(offerJson(extra: extra))!;

/// Réponse `200` de l'acceptation : la course rendue.
const OfferAccepted demoAccepted = OfferAccepted(rideId: demoRideId);

/// Faux accès au cœur : le test décide de chaque réponse.
class FakeOfferGateway implements OfferGateway {
  FakeOfferGateway({CurrentOffer? current}) : current = current ?? CurrentOffer(offer: demoOffer());

  /// Rendu par [loadCurrent] ; `null` : `204`. Ignoré si [loadError] est posé.
  CurrentOffer? current;

  /// Exception levée par [loadCurrent] (coupure, refus du cœur).
  Object? loadError;

  /// Si posé, les réponses attendent ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Si posé, [loadCurrent] attend ce signal : l'état « lecture en cours » est visible.
  Completer<void>? loadGate;

  /// Réponses données, dans l'ordre, à chaque appel d'[accept] puis de [decline] ;
  /// par défaut le cœur accepte ou prend le refus en compte.
  final List<OfferAnswerResult> acceptResults = <OfferAnswerResult>[];
  final List<OfferAnswerResult> declineResults = <OfferAnswerResult>[];

  /// Exception levée par [accept] et [decline] (erreur interne).
  Object? answerError;

  int loadCount = 0;
  final List<(String offerId, String key)> accepts = <(String, String)>[];
  final List<(String offerId, String key)> declines = <(String, String)>[];

  @override
  Future<CurrentOffer?> loadCurrent() async {
    loadCount++;
    if (loadGate != null) await loadGate!.future;
    if (loadError != null) throw loadError!;
    return current;
  }

  @override
  Future<OfferAnswerResult> accept(String offerId, {required String idempotencyKey}) async {
    accepts.add((offerId, idempotencyKey));
    if (gate != null) await gate!.future;
    if (answerError != null) throw answerError!;
    return acceptResults.isEmpty ? demoAccepted : acceptResults.removeAt(0);
  }

  @override
  Future<OfferAnswerResult> decline(String offerId, {required String idempotencyKey}) async {
    declines.add((offerId, idempotencyKey));
    if (gate != null) await gate!.future;
    if (answerError != null) throw answerError!;
    return declineResults.isEmpty ? const OfferDeclined() : declineResults.removeAt(0);
  }
}

/// Faux état du réseau du téléphone.
class FakeNetwork implements NetworkStatus {
  bool online = true;

  @override
  Future<bool> get isOnline async => online;

  @override
  Stream<bool> get onlineChanges => const Stream<bool>.empty();
}

/// Minuterie qui ne tourne jamais : le test appelle `tick()` du contrôleur lui-même.
class FakeTimer implements Timer {
  bool cancelled = false;

  @override
  void cancel() => cancelled = true;

  @override
  bool get isActive => !cancelled;

  @override
  int get tick => 0;
}

/// Tout ce qu'il faut pour jouer l'écran ou le contrôleur sans réseau ni horloge réelle.
class OfferEnv {
  OfferEnv({FakeOfferGateway? gateway, this.extraOverrides = const <Override>[]})
    : gateway = gateway ?? FakeOfferGateway() {
    now = demoNow;
    container = ProviderContainer(overrides: overrides);
    addTearDown(container.dispose);
  }

  final FakeOfferGateway gateway;
  final FakeNetwork network = FakeNetwork();

  /// Dépendances d'autres écrans (course, service) ajoutées à celles de la proposition.
  final List<Override> extraOverrides;
  final List<FakeTimer> timers = <FakeTimer>[];

  /// Horloge du téléphone, que le test fait avancer.
  late DateTime now;
  late final ProviderContainer container;

  List<Override> get overrides => <Override>[
    offerGatewayProvider.overrideWithValue(gateway),
    offerClockProvider.overrideWithValue(() => now),
    networkStatusProvider.overrideWithValue(network),
    offerTimerFactoryProvider.overrideWithValue((Duration period, void Function(Timer) callback) {
      final FakeTimer timer = FakeTimer();
      timers.add(timer);
      return timer;
    }),
    ...extraOverrides,
  ];

  OfferController get controller => container.read(offerControllerProvider.notifier);

  /// Démarre le contrôleur et attend la fin de la lecture.
  Future<void> start() async {
    container.read(offerControllerProvider);
    await pumpEventQueue();
  }

  /// Fait avancer l'horloge puis la minuterie d'une seconde, [seconds] fois.
  Future<void> advance(int seconds) async {
    for (int i = 0; i < seconds; i++) {
      now = now.add(const Duration(seconds: 1));
      controller.tick();
      await pumpEventQueue();
    }
  }
}

/// Téléphone en portrait au gabarit de référence de la charte (360 × 800 dp).
void usePhonePortrait(WidgetTester tester) {
  tester.view.devicePixelRatio = 1.0;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
}

/// Écran de la course proposée seul, avec le thème « grandes tailles » de l'app.
Future<void> pumpOffer(
  WidgetTester tester,
  OfferEnv env, {
  double textScale = 1.0,
  Key? boundaryKey,
  void Function(String rideId)? onAccepted,
  bool settle = true,
}) async {
  usePhonePortrait(tester);
  Widget app = MaterialApp(
    debugShowCheckedModeBanner: false,
    theme: FidjuTheme.light(tablet: true),
    locale: const Locale('fr'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    builder: (BuildContext context, Widget? child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
      child: child!,
    ),
    home: OfferScreen(onAccepted: onAccepted),
  );
  if (boundaryKey != null) app = RepaintBoundary(key: boundaryKey, child: app);
  await tester.pumpWidget(UncontrolledProviderScope(container: env.container, child: app));
  // La lecture est asynchrone : laisser le temps aux Futures du faux accès.
  await tester.runAsync(() => Future<void>.delayed(Duration.zero));
  if (settle) {
    await tester.pumpAndSettle();
  } else {
    await tester.pump();
  }
}

AppLocalizations frTexts() => lookupAppLocalizations(const Locale('fr'));
