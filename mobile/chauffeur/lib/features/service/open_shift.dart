import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'close_controller.dart';
import 'close_state.dart';
import 'service_controller.dart';
import 'service_state.dart';
import 'shift_models.dart';

/// Identifiant du service ouvert, `null` s'il n'y en a pas.
///
/// Un service est « ouvert » quand le cœur l'a accepté et ne l'a pas encore fermé ; une
/// ouverture seulement enregistrée sur le téléphone n'en est pas une (ADR 0065,
/// décision 1). Sans session, l'état du service n'est même pas lu. Lu par le suivi des
/// positions et par l'écran gardé allumé.
final Provider<String?> openShiftIdProvider = Provider<String?>((Ref ref) {
  if (ref.watch(sessionControllerProvider).value is! SessionSignedIn) return null;
  final Shift? shift = ref.watch(serviceControllerProvider.select((ServiceState state) => state.shift));
  final bool shiftClosed = ref.watch(serviceControllerProvider.select((ServiceState state) => state.shiftClosed));
  final ClosePhase closePhase = ref.watch(closeControllerProvider.select((CloseState state) => state.phase));
  return shift != null && !shiftClosed && closePhase != ClosePhase.closed ? shift.id : null;
});
