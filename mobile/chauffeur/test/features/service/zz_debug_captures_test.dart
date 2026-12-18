import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import '../ride/ride_captures_test.dart' show capture;
import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);
  final AppLocalizations fr = frTexts();
  testWidgets('zz debug', (tester) async {
    final StringBuffer log = StringBuffer();
    final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
    final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
    final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
    final c = await pumpService(tester, gateway, close: close, queue: queue);
    log.writeln('before: vehicle=${c.read(serviceControllerProvider).context.tablet.vehicle} loads=${gateway.loadCount}');
    gateway.context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm));
    await c.read(serviceControllerProvider.notifier).recheckOpenShift();
    await tester.pumpAndSettle();
    log.writeln('loads=${gateway.loadCount} vehicle=${c.read(serviceControllerProvider).context.tablet.vehicle}');
    log.writeln('capture=$capture after recheck: phase=${c.read(serviceControllerProvider).phase} toSettle=${c.read(serviceControllerProvider.notifier).shiftToSettleId} unavailable=${c.read(serviceControllerProvider).contextUnavailable}');
    log.writeln('texts: ${find.byType(Text).evaluate().map((e) => (e.widget as Text).data).toList()}');
    await tester.tap(find.widgetWithText(ServiceButton, fr.serviceStart));
    await tester.pumpAndSettle();
    log.writeln('after tap: phase=${c.read(serviceControllerProvider).phase} toSettle=${c.read(serviceControllerProvider.notifier).shiftToSettleId}');
    log.writeln('texts: ${find.byType(Text).evaluate().map((e) => (e.widget as Text).data).toList()}');
    fail('DEBUG\n$log');
  });
}
