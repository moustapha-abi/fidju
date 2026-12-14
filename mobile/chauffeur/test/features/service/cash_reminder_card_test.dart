import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_format.dart' show formatXof;
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/cash_reminder.dart' show queuedCashReminderProvider;
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart' show ProviderContainer;
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../offer/offer_fakes.dart' as offer_fakes show FakeTimer, demoNow, demoOffer;
import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway, completedRide;
import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction, completeAction;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'service_fakes.dart';

/// Rappel d'un encaissement en espèces en file sur « Disponible » (L1-PAY-01).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();
  const Key reminderKey = ValueKey<String>('rappel-encaissement-en-file');

  Finder reminder() => find.byKey(reminderKey);
  Finder service(String label) => find.widgetWithText(ServiceButton, label);

  TextButton textButton(WidgetTester tester, String label) =>
      tester.widget<TextButton>(find.descendant(of: service(label), matching: find.byType(TextButton)));

  Future<ProviderContainer> pumpAvailable(
    WidgetTester tester,
    FakeQueueGateway queue, {
    double textScale = 1.0,
    FakeCashGateway? cash,
  }) => pumpService(
    tester,
    FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    textScale: textScale,
    queue: queue,
    extra: <Override>[
      cashGatewayProvider.overrideWithValue(cash ?? FakeCashGateway()),
      waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
      rideGatewayProvider.overrideWithValue(FakeRideGateway(ride: completedRide())),
    ],
  );

  testWidgets('encaissement en file : la carte s\'affiche au-dessus de l\'état, avec les textes de l\'app', (
    tester,
  ) async {
    await pumpAvailable(tester, FakeQueueGateway(<OutboxPendingAction>[cashAction(amountXof: 1900)]));

    expect(reminder(), findsOneWidget);
    expect(find.text(fr.cashQueuedTitle), findsOneWidget);
    expect(find.text('Encaissement en file, pas encore reçu par FIDJU'), findsOneWidget);
    expect(find.text(fr.cashReminderQueuedText), findsOneWidget);
    expect(fr.cashReminderQueuedText, 'Gardez le téléphone allumé.');
    expect(find.text(fr.offerAmountValue(formatXof(1900))), findsWidgets);
    expect(find.text(fr.cashReminderSee), findsOneWidget);
    // Au-dessus de l'état « Disponible ».
    expect(
      tester.getTopLeft(reminder()).dy,
      lessThan(tester.getTopLeft(find.text(fr.serviceAvailableTitle)).dy),
    );
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
  });

  testWidgets('la carte fait au moins 64 dp et n\'utilise pas le rouge', (tester) async {
    await pumpAvailable(tester, FakeQueueGateway(<OutboxPendingAction>[cashAction()]));

    expect(tester.getSize(reminder()).height, greaterThanOrEqualTo(64));
    final Iterable<Color?> colors = tester
        .widgetList<Text>(find.descendant(of: reminder(), matching: find.byType(Text)))
        .map((Text t) => t.style?.color);
    expect(colors, isNot(contains(FidjuColors.red)));
    final Iterable<Icon> icons = tester.widgetList<Icon>(find.descendant(of: reminder(), matching: find.byType(Icon)));
    expect(icons.map((Icon i) => i.color), isNot(contains(FidjuColors.red)));
  });

  testWidgets('« Course hélée » et « Fermer mon service » restent actifs', (tester) async {
    await pumpAvailable(tester, FakeQueueGateway(<OutboxPendingAction>[cashAction()]));

    expect(reminder(), findsOneWidget);
    expect(textButton(tester, fr.hailedButton).onPressed, isNotNull);
    expect(textButton(tester, fr.serviceCloseShift).onPressed, isNotNull);
  });

  testWidgets('sans encaissement en file, ni carte ni texte du rappel', (tester) async {
    await pumpAvailable(tester, FakeQueueGateway(<OutboxPendingAction>[completeAction()]));

    expect(reminder(), findsNothing);
    expect(find.text(fr.cashQueuedTitle), findsNothing);
    expect(find.text(fr.cashReminderSee), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
  });

  testWidgets('le rappel disparaît quand FIDJU a reçu l\'encaissement, sans redémarrage', (tester) async {
    final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
    await pumpAvailable(tester, queue);
    expect(reminder(), findsOneWidget);

    queue.deliver('k-cash');
    await tester.pumpAndSettle();

    expect(reminder(), findsNothing);
    expect(find.text(fr.cashQueuedTitle), findsNothing);
    expect(textButton(tester, fr.hailedButton).onPressed, isNotNull);
  });

  testWidgets('le rappel apparaît quand un encaissement est mis en file pendant « Disponible »', (tester) async {
    final FakeQueueGateway queue = FakeQueueGateway();
    await pumpAvailable(tester, queue);
    expect(reminder(), findsNothing);

    queue.items.add(cashAction());
    queue.publish();
    await tester.pumpAndSettle();

    expect(reminder(), findsOneWidget);
  });

  testWidgets('une lecture de la file en échec retire la carte, sans lever', (tester) async {
    final _FailingQueueGateway queue = _FailingQueueGateway(<OutboxPendingAction>[cashAction()]);
    await pumpAvailable(tester, queue);
    expect(reminder(), findsOneWidget);

    queue.fail();
    await tester.pumpAndSettle();

    expect(tester.takeException(), isNull);
    expect(reminder(), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(textButton(tester, fr.hailedButton).onPressed, isNotNull);
  });

  testWidgets('sans file locale fournie, « Disponible » reste intact', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    );

    expect(reminder(), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
  });

  testWidgets('toucher la carte ouvre l\'encaissement en file de la course, puis « Je suis disponible » revient', (
    tester,
  ) async {
    final FakeCashGateway cash = FakeCashGateway()..pending = 'k-cash';
    await pumpAvailable(tester, FakeQueueGateway(<OutboxPendingAction>[cashAction()]), cash: cash);

    await tester.tap(reminder());
    await tester.pumpAndSettle();

    expect(find.byType(CashPaymentScreen), findsOneWidget);
    expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
    expect(find.text(fr.cashQueuedTitle), findsOneWidget);

    await tester.tap(find.text(fr.cashAvailable));
    await tester.pumpAndSettle();

    expect(find.byType(CashPaymentScreen), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(reminder(), findsOneWidget);
  });

  testWidgets('valeur, erreur, même valeur : la carte réapparaît quand la lecture redevient correcte', (
    tester,
  ) async {
    final _FailingQueueGateway queue = _FailingQueueGateway(<OutboxPendingAction>[cashAction()]);
    await pumpAvailable(tester, queue);
    expect(reminder(), findsOneWidget);

    queue.fail();
    await tester.pumpAndSettle();
    expect(reminder(), findsNothing);

    queue.recover();
    await tester.pumpAndSettle();

    expect(tester.takeException(), isNull);
    expect(reminder(), findsOneWidget);
  });

  testWidgets('remise à zéro (changement de compte) : le rappel du compte d\'avant ne reste pas affiché', (
    tester,
  ) async {
    final _SwitchingQueueGateway queue = _SwitchingQueueGateway(<OutboxPendingAction>[cashAction()]);
    final ProviderContainer container = await pumpAvailable(tester, queue);
    expect(reminder(), findsOneWidget);

    // Comme `ServiceScopeListener._reset` : le fournisseur est reconstruit, et le flux du
    // compte suivant n'a encore rien émis. Riverpod garde alors la valeur d'avant en
    // `AsyncLoading` : sans le test `isLoading`, la carte du compte A resterait affichée.
    queue.nextAccount = true;
    container.invalidate(queuedCashReminderProvider);
    await tester.pump();

    expect(container.read(queuedCashReminderProvider).isLoading, isTrue);
    expect(reminder(), findsNothing);
    expect(find.text(fr.cashQueuedTitle), findsNothing);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);

    // Le flux du compte suivant émet enfin (rien en file) : toujours aucune carte.
    queue.nextAccountFeed.add(<OutboxPendingAction>[]);
    await tester.pumpAndSettle();
    expect(reminder(), findsNothing);
  });

  testWidgets('une proposition reçue pendant la consultation du rappel ferme la route et passe devant', (
    tester,
  ) async {
    final FakeCashGateway cash = FakeCashGateway()..pending = 'k-cash';
    final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
    final ProviderContainer container = await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      queue: queue,
      extra: <Override>[
        cashGatewayProvider.overrideWithValue(cash),
        waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
        rideGatewayProvider.overrideWithValue(FakeRideGateway(ride: completedRide())),
        offerClockProvider.overrideWithValue(() => offer_fakes.demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => offer_fakes.FakeTimer(),
        ),
      ],
    );

    await tester.tap(reminder());
    await tester.pumpAndSettle();
    expect(find.byType(CashPaymentScreen), findsOneWidget);

    container.read(offerControllerProvider.notifier).onLiveOffer(offer_fakes.demoOffer());
    await tester.pumpAndSettle();

    expect(find.byType(CashPaymentScreen), findsNothing);
    expect(find.text(fr.offerTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('texte à 130 % : la carte reste lisible et touchable', (tester) async {
    await pumpAvailable(
      tester,
      FakeQueueGateway(<OutboxPendingAction>[cashAction()]),
      textScale: 1.3,
    );

    expect(tester.takeException(), isNull);
    expect(reminder(), findsOneWidget);
    expect(tester.getSize(reminder()).height, greaterThanOrEqualTo(64));
  });
}

/// File dont le flux passe en erreur après une première liste : la dernière valeur reste
/// connue du fournisseur, la carte ne doit plus s'afficher.
class _FailingQueueGateway extends FakeQueueGateway {
  _FailingQueueGateway(super.initial);

  final StreamController<List<OutboxPendingAction>> _controller = StreamController<List<OutboxPendingAction>>();

  @override
  Stream<List<OutboxPendingAction>> watchPending() async* {
    yield List<OutboxPendingAction>.of(items);
    yield* _controller.stream;
  }

  void fail() => _controller.addError(StateError('file illisible'));

  /// La lecture redevient correcte, avec la même liste qu'avant l'erreur.
  void recover() => _controller.add(List<OutboxPendingAction>.of(items));
}

/// File dont la lecture, une fois [nextAccount] posé, rend le flux du compte suivant : il
/// n'a encore rien émis tant que le test ne l'alimente pas ([nextAccountFeed]).
class _SwitchingQueueGateway extends FakeQueueGateway {
  _SwitchingQueueGateway(super.initial);

  bool nextAccount = false;
  final StreamController<List<OutboxPendingAction>> nextAccountFeed =
      StreamController<List<OutboxPendingAction>>();

  @override
  Stream<List<OutboxPendingAction>> watchPending() => nextAccount ? nextAccountFeed.stream : super.watchPending();
}
