import 'dart:async';
import 'dart:io';

import 'package:chauffeur/data/local/database_key.dart';
import 'package:chauffeur/data/local/encrypted_database.dart';
import 'package:chauffeur/data/local/local_databases.dart';
import 'package:chauffeur/features/startup/local_database_gate.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:path/path.dart' as p;

import '../../data/local/database_key_test.dart' show FakeSecureStore;

/// Chemin et clé fictifs : ils ne doivent figurer dans aucun texte de l'écran ni journal.
const String _secretPath = '/data/user/0/sn.fidju.chauffeur/files/fidju_db/fidju_outbox.db';
final String _secretKey = generateDatabaseKey();

void main() {
  late Directory tmp;
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  setUpAll(DakarTime.ensureInitialized);
  setUp(() => tmp = Directory.systemTemp.createTempSync('fidju_gate_test_'));
  tearDown(() {
    if (tmp.existsSync()) tmp.deleteSync(recursive: true);
  });

  Future<LocalDatabases> openReal(FakeSecureStore store, [String name = 'fidju_db']) =>
      LocalDatabases.open(directory: Directory(p.join(tmp.path, name)), keyStore: store);

  void phone(WidgetTester tester, {double textScale = 1.0}) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    if (textScale != 1.0) {
      tester.platformDispatcher.textScaleFactorTestValue = textScale;
      addTearDown(tester.platformDispatcher.clearAllTestValues);
    }
  }

  Widget gate({
    required LocalDatabasesOpener open,
    LocalDatabases? opened,
    void Function(LocalDatabases)? onBuilt,
  }) => LocalDatabaseGate(
    open: open,
    opened: opened,
    builder: (BuildContext context, LocalDatabases databases) {
      onBuilt?.call(databases);
      return const Directionality(textDirection: TextDirection.ltr, child: Text('app-ouverte'));
    },
  );

  Finder retryButton() => find.widgetWithText(TextButton, fr.localDatabaseRetry);

  group('première ouverture', () {
    test('réussie : rend les bases', () async {
      final FakeSecureStore store = FakeSecureStore();
      final LocalDatabases dbs = await openReal(store);

      expect(await tryOpenLocalDatabases(() async => dbs), same(dbs));

      await dbs.close();
    });

    test('ouverture réelle : la clé va dans le stockage sécurisé fourni, jamais ailleurs', () async {
      final FakeSecureStore store = FakeSecureStore();

      final LocalDatabases dbs = await openLocalDatabases(
        keyStore: store,
        directory: Directory(p.join(tmp.path, 'fidju_db')),
      );

      expect(store.writtenKeys, <String>[databaseKeyStorageName]);
      await dbs.close();
    });

    test('toute exception d\'ouverture donne null, sans rien relancer ni journaliser', () async {
      final List<String> printed = <String>[];
      final List<Object> failures = <Object>[
        const DatabaseKeyException(DatabaseKeyProblem.missingWithData),
        const DatabaseKeyException(DatabaseKeyProblem.unreadable),
        const DatabaseKeyException(DatabaseKeyProblem.invalid),
        const EncryptedDatabaseException(EncryptedDatabaseProblem.cipherUnavailable),
        const EncryptedDatabaseException(EncryptedDatabaseProblem.unreadable),
        const FileSystemException('Création impossible', _secretPath),
        StateError('clé $_secretKey'),
        ArgumentError('Clé de base invalide.'),
        UnimplementedError('plugin absent'),
      ];

      await Zone.current
          .fork(
            specification: ZoneSpecification(
              print: (Zone self, ZoneDelegate parent, Zone zone, String line) => printed.add(line),
            ),
          )
          .run(() async {
            for (final Object failure in failures) {
              expect(await tryOpenLocalDatabases(() => Future<LocalDatabases>.error(failure)), isNull);
              // Levée avant même de rendre un Future.
              expect(await tryOpenLocalDatabases(() => throw failure), isNull);
            }
          });

      expect(printed, isEmpty);
    });

    test('clé absente alors que des bases existent : rien n\'est effacé, écrit ni ouvert en clair', () async {
      final FakeSecureStore store = FakeSecureStore();
      final LocalDatabases first = await openReal(store);
      await first.close();
      final Directory dir = Directory(p.join(tmp.path, 'fidju_db'));
      final Map<String, int> sizes = <String, int>{
        for (final FileSystemEntity f in dir.listSync()) f.path: (f as File).lengthSync(),
      };
      store.values.clear();
      store.writtenKeys.clear();

      final LocalDatabases? result = await tryOpenLocalDatabases(() => openReal(store));

      expect(result, isNull);
      expect(store.writtenKeys, isEmpty);
      expect(store.values, isEmpty);
      expect(<String, int>{for (final FileSystemEntity f in dir.listSync()) f.path: (f as File).lengthSync()}, sizes);
    });
  });

  group('écran d\'échec', () {
    testWidgets('titre, consigne et « Réessayer » à 360 × 800, sans chemin ni clé ni code', (tester) async {
      phone(tester);

      await tester.pumpWidget(gate(open: () => throw StateError('$_secretPath $_secretKey'), opened: null));
      await tester.pumpAndSettle();

      expect(find.text(fr.localDatabaseErrorTitle), findsOneWidget);
      expect(find.text(fr.localDatabaseErrorText), findsOneWidget);
      expect(find.text(fr.localDatabaseErrorAdvice), findsOneWidget);
      expect(retryButton(), findsOneWidget);
      expect(find.text('app-ouverte'), findsNothing);
      // La consigne dit de prévenir le gestionnaire et ne promet pas que rien n'est perdu.
      expect(fr.localDatabaseErrorAdvice, contains('gestionnaire de flotte'));
      expect(fr.localDatabaseErrorAdvice, isNot(contains('rien n’est perdu')));
      final String shown = tester.widgetList<Text>(find.byType(Text)).map((Text t) => t.data ?? '').join('\n');
      expect(shown, isNot(contains(_secretPath)));
      expect(shown, isNot(contains(_secretKey)));
      expect(tester.takeException(), isNull);
    });

    for (final double scale in <double>[1.0, 1.3]) {
      testWidgets('bouton d\'au moins 64 dp, aucun débordement (texte à ${(scale * 100).round()} %)', (tester) async {
        phone(tester, textScale: scale);

        await tester.pumpWidget(gate(open: () async => throw StateError('x'), opened: null));
        await tester.pumpAndSettle();

        expect(tester.getSize(retryButton()).height, greaterThanOrEqualTo(64));
        expect(tester.getSize(retryButton()).width, greaterThanOrEqualTo(48));
        expect(tester.takeException(), isNull);
        // Le bouton reste visible à l'écran, sans défiler.
        expect(tester.getRect(retryButton()).bottom, lessThanOrEqualTo(800));
      });
    }

    testWidgets('« Réessayer » rouvre sans redémarrer : l\'app apparaît, bases fournies une fois', (tester) async {
      phone(tester);
      final LocalDatabases? dbs = await tester.runAsync(() => openReal(FakeSecureStore()));
      int opens = 0;
      final List<LocalDatabases> built = <LocalDatabases>[];
      await tester.pumpWidget(
        gate(
          open: () async {
            opens++;
            return dbs!;
          },
          opened: null,
          onBuilt: built.add,
        ),
      );

      await tester.tap(retryButton());
      await tester.pumpAndSettle();

      expect(opens, 1);
      expect(find.text('app-ouverte'), findsOneWidget);
      expect(find.text(fr.localDatabaseErrorTitle), findsNothing);
      expect(built, <LocalDatabases>[dbs!]);
    });

    testWidgets('double toucher : une seule ouverture ; bouton inactif et libellé « en cours »', (tester) async {
      phone(tester);
      final Completer<LocalDatabases> pending = Completer<LocalDatabases>();
      int opens = 0;
      await tester.pumpWidget(
        gate(
          open: () {
            opens++;
            return pending.future;
          },
          opened: null,
        ),
      );

      // Deux touchers avant toute reconstruction de l'écran : le deuxième doit être ignoré.
      await tester.tap(retryButton());
      await tester.tap(retryButton());
      await tester.pump();

      expect(opens, 1);
      final Finder busy = find.widgetWithText(TextButton, fr.localDatabaseRetrying);
      expect(busy, findsOneWidget);
      expect(tester.widget<TextButton>(busy).onPressed, isNull);

      // Toucher le bouton inactif n'ouvre rien non plus.
      await tester.tap(busy, warnIfMissed: false);
      await tester.pump();
      expect(opens, 1);

      pending.completeError(StateError('échec'));
      await tester.pumpAndSettle();
    });

    testWidgets('nouvel essai qui échoue : l\'écran le dit, le bouton redevient actif, un autre essai est possible',
        (tester) async {
      phone(tester);
      int opens = 0;
      await tester.pumpWidget(
        gate(
          open: () async {
            opens++;
            throw const DatabaseKeyException(DatabaseKeyProblem.unreadable);
          },
          opened: null,
        ),
      );

      await tester.tap(retryButton());
      await tester.pumpAndSettle();

      expect(opens, 1);
      expect(find.text(fr.localDatabaseErrorAgainText), findsOneWidget);
      expect(find.text(fr.localDatabaseErrorText), findsNothing);
      expect(tester.widget<TextButton>(retryButton()).onPressed, isNotNull);

      await tester.tap(retryButton());
      await tester.pumpAndSettle();

      expect(opens, 2);
      expect(find.text(fr.localDatabaseErrorAgainText), findsOneWidget);
    });

    testWidgets('pendant un nouvel essai après un échec : texte de base, pas « Toujours impossible » ; résultat annoncé',
        (tester) async {
      phone(tester);
      Completer<LocalDatabases>? pending;
      int opens = 0;
      await tester.pumpWidget(
        gate(
          open: () {
            opens++;
            return opens == 1 ? Future<LocalDatabases>.error(StateError('x')) : (pending = Completer<LocalDatabases>()).future;
          },
          opened: null,
        ),
      );
      Finder live(String text) => find.ancestor(
        of: find.text(text),
        matching: find.byWidgetPredicate((Widget w) => w is Semantics && w.properties.liveRegion == true),
      );

      await tester.tap(retryButton());
      await tester.pumpAndSettle();
      expect(find.text(fr.localDatabaseErrorAgainText), findsOneWidget);
      expect(live(fr.localDatabaseErrorAgainText), findsOneWidget);

      await tester.tap(retryButton());
      await tester.pump();

      expect(find.text(fr.localDatabaseErrorAgainText), findsNothing);
      expect(find.text(fr.localDatabaseErrorText), findsOneWidget);
      expect(live(fr.localDatabaseErrorText), findsOneWidget);

      pending!.completeError(StateError('encore'));
      await tester.pumpAndSettle();

      expect(find.text(fr.localDatabaseErrorAgainText), findsOneWidget);
      expect(opens, 2);
    });

    testWidgets('l\'écran d\'échec n\'est pas effacé par une reconstruction du parent', (tester) async {
      phone(tester);
      int opens = 0;
      Widget app() => gate(
        open: () async {
          opens++;
          throw StateError('x');
        },
        opened: null,
      );

      await tester.pumpWidget(app());
      await tester.pumpWidget(app());

      expect(opens, 0);
      expect(find.text(fr.localDatabaseErrorTitle), findsOneWidget);
    });
  });

  group('bases ouvertes', () {
    testWidgets('première ouverture réussie : l\'app est construite aussitôt, sans nouvelle ouverture', (tester) async {
      final LocalDatabases? dbs = await tester.runAsync(() => openReal(FakeSecureStore()));
      int opens = 0;
      final List<LocalDatabases> built = <LocalDatabases>[];

      await tester.pumpWidget(
        gate(
          open: () async {
            opens++;
            return dbs!;
          },
          opened: dbs,
          onBuilt: built.add,
        ),
      );
      // Reconstruction : l'app n'est pas reconstruite et rien n'est rouvert.
      await tester.pumpWidget(
        gate(
          open: () async {
            opens++;
            return dbs!;
          },
          opened: dbs,
          onBuilt: built.add,
        ),
      );

      expect(find.text('app-ouverte'), findsOneWidget);
      expect(opens, 0);
      expect(built, hasLength(1));
      expect(dbs!.isClosed, isFalse);
    });

    testWidgets('quand l\'app quitte l\'arbre, les bases sont fermées, une seule fois', (tester) async {
      final LocalDatabases? dbs = await tester.runAsync(() => openReal(FakeSecureStore()));
      await tester.pumpWidget(gate(open: () async => dbs!, opened: dbs));
      expect(dbs!.isClosed, isFalse);

      await tester.pumpWidget(const SizedBox.shrink());

      expect(dbs.isClosed, isTrue);
      // Une deuxième fermeture est sans effet.
      await tester.runAsync(dbs.close);
    });

    testWidgets('ouverture terminée après la fermeture de l\'écran : les bases sont fermées aussitôt', (tester) async {
      phone(tester);
      final LocalDatabases? dbs = await tester.runAsync(() => openReal(FakeSecureStore()));
      final Completer<LocalDatabases> pending = Completer<LocalDatabases>();
      await tester.pumpWidget(gate(open: () => pending.future, opened: null));
      await tester.tap(retryButton());
      await tester.pump();

      await tester.pumpWidget(const SizedBox.shrink());
      pending.complete(dbs!);
      await tester.pump();

      expect(dbs.isClosed, isTrue);
    });
  });
}
