import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

/// Garde de navigation : renvoie l'adresse vers laquelle rediriger, ou `null`
/// pour laisser passer.
///
/// Une garde lit l'état par [ref] (session absente, service ouvert, appareil
/// révoqué…). Elle ne sert qu'à l'affichage : l'autorisation reste au cœur
/// (ADR 0055, décision 1). Elle doit renvoyer `null` sur l'adresse de
/// destination pour ne pas boucler.
typedef RouteGuard = String? Function(Ref ref, GoRouterState state);
