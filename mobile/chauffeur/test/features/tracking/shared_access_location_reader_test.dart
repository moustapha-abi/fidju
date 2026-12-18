import 'dart:async';

import 'package:chauffeur/features/tracking/shared_access_location_reader.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

import 'tracking_fakes.dart' show FakeLocationReader;

/// Lecteur dont chaque demande d'autorisation attend son tour de réponse (dialogue ouvert).
class _DialogReader extends FakeLocationReader {
  final List<Completer<LocationAccess>> dialogs = <Completer<LocationAccess>>[];

  @override
  Future<LocationAccess> requestAccess() {
    requests++;
    final Completer<LocationAccess> dialog = Completer<LocationAccess>();
    dialogs.add(dialog);
    return dialog.future;
  }
}

void main() {
  test('deux demandes en même temps : un seul dialogue, la même réponse pour les deux', () async {
    final _DialogReader inner = _DialogReader();
    final SharedAccessLocationReader reader = SharedAccessLocationReader(inner);

    final Future<LocationAccess> first = reader.requestAccess();
    final Future<LocationAccess> second = reader.requestAccess();
    expect(inner.requests, 1);

    inner.dialogs.single.complete(LocationAccess.granted);
    expect(await first, LocationAccess.granted);
    expect(await second, LocationAccess.granted);
  });

  test('une demande faite après la réponse ouvre un nouveau dialogue', () async {
    final _DialogReader inner = _DialogReader();
    final SharedAccessLocationReader reader = SharedAccessLocationReader(inner);

    final Future<LocationAccess> first = reader.requestAccess();
    inner.dialogs.single.complete(LocationAccess.notGranted);
    expect(await first, LocationAccess.notGranted);

    final Future<LocationAccess> again = reader.requestAccess();
    expect(inner.requests, 2);
    inner.dialogs.last.complete(LocationAccess.granted);
    expect(await again, LocationAccess.granted);
  });

  test('un échec de la demande est rendu aux deux, puis la demande suivante repart', () async {
    final _DialogReader inner = _DialogReader();
    final SharedAccessLocationReader reader = SharedAccessLocationReader(inner);

    final Future<LocationAccess> first = reader.requestAccess();
    final Future<LocationAccess> second = reader.requestAccess();
    final Future<void> firstFailed = expectLater(first, throwsStateError);
    final Future<void> secondFailed = expectLater(second, throwsStateError);
    inner.dialogs.single.completeError(StateError('panne'));
    await firstFailed;
    await secondFailed;

    final Future<LocationAccess> again = reader.requestAccess();
    expect(inner.requests, 2);
    inner.dialogs.last.complete(LocationAccess.granted);
    expect(await again, LocationAccess.granted);
  });

  test('état de l\'autorisation, lecture et réglages passent tels quels', () async {
    final FakeLocationReader inner = FakeLocationReader(access: LocationAccess.deniedForever);
    final SharedAccessLocationReader reader = SharedAccessLocationReader(inner);

    expect(await reader.checkAccess(), LocationAccess.deniedForever);
    final LocationFix fix = await reader.read(timeLimit: const Duration(seconds: 3));
    expect(fix.longitude, -16.2);
    expect(inner.reads, 1);
    expect(await reader.openAppSettings(), isTrue);
    expect(await reader.openLocationSettings(), isTrue);
  });
}
