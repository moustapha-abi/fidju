import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'features/alert/alert_fakes.dart' show FakeNetworkStatus;
import 'support/auth_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  testWidgets('sans compte : « Mes courses » sur l\'accueil, puis « Se connecter » et « Retour »', (
    WidgetTester tester,
  ) async {
    final ProviderContainer container = ProviderContainer(
      overrides: [
        tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(container: container, child: const PassagerApp()),
    );
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey<String>('account-open')), findsNothing);

    await tester.ensureVisible(find.byKey(const ValueKey<String>('my-rides-open')));
    await tester.tap(find.byKey(const ValueKey<String>('my-rides-open')));
    await tester.pumpAndSettle();
    expect(find.text(fr.myRidesSignedOut), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey<String>('my-rides-back')));
    await tester.pumpAndSettle();
    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
