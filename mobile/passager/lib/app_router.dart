import 'package:fidju_shared/fidju_shared.dart';
import 'package:go_router/go_router.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';

import 'features/account/account_deletion_screen.dart';
import 'features/account/account_routes.dart';
import 'features/account/account_screen.dart';
import 'features/auth/login_screen.dart';
import 'features/auth/return_location.dart';
import 'features/cancel/cancel_route.dart';
import 'features/cancel/cancel_screen.dart';
import 'features/ride/destination/destination_screen.dart';
import 'features/ride/price/price_route.dart';
import 'features/ride/price/price_screen.dart';
import 'features/ride/tracking/searching_screen.dart';
import 'features/ride/tracking/tracking_route.dart';
import 'features/rides/my_rides_route.dart';
import 'features/rides/my_rides_screen.dart';
import 'features/share/share_route.dart';
import 'features/share/share_screen.dart';
import 'home/home_screen.dart';

part 'app_router.g.dart';

/// Routeur de l'app passager.
///
/// Seules les routes déclarées ici existent : toute autre adresse ramène à
/// l'accueil. Les liens profonds du système sont ignorés
/// (`acceptPlatformLinks` reste à faux, voir [createFidjuRouter]). Les gardes
/// de session ne protègent aucune route avant « Commander » (ADR 0061, point 3) :
/// la connexion (`/connexion`) s'ouvre par `requireSession`.
@Riverpod(keepAlive: true)
GoRouter appRouter(Ref ref) => createFidjuRouter(
  ref,
  routes: <RouteBase>[
    GoRoute(
      path: '/',
      builder: (context, state) => const HomeScreen(),
    ),
    // Sans session : la connexion n'est demandée qu'à « Commander » (ADR 0061, décision 3).
    GoRoute(
      path: destinationRoutePath,
      builder: (context, state) => const DestinationScreen(),
    ),
    GoRoute(
      path: loginLocation,
      builder: (context, state) =>
          LoginScreen(returnTo: state.uri.queryParameters[loginReturnParameter]),
    ),
    // Le prix aussi se voit sans session (ADR 0061, décision 3).
    GoRoute(
      path: priceRoutePath,
      builder: (context, state) => const PriceScreen(),
    ),
    // Suivi de la course commandée : la course vient de `orderProvider`, rien
    // ne passe par l'adresse.
    GoRoute(
      path: trackingRoutePath,
      builder: (context, state) => const SearchingScreen(),
    ),
    // Annulation par le passager (L1-RID-04) : écran plein ouvert par-dessus le suivi, qui
    // reste monté dessous. Rien ne passe par l'adresse : ni course, ni raison, ni clé.
    GoRoute(
      path: cancelRoutePath,
      builder: (context, state) => const CancelScreen(),
    ),
    // Partage du trajet par lien (L1-RID-04) : ouvert par-dessus le suivi. Rien ne passe par
    // l'adresse : ni course, ni numéro, ni clé.
    GoRoute(
      path: shareRoutePath,
      builder: (context, state) => const ShareScreen(),
    ),
    // « Mes courses » (L1-PAY-04) : ouverte avec ou sans compte, l'écran propose de se connecter.
    GoRoute(
      path: myRidesRoutePath,
      builder: (context, state) => const MyRidesScreen(),
    ),
    // Compte et suppression du compte (L1-ACC-03).
    GoRoute(
      path: accountRoutePath,
      builder: (context, state) => const AccountScreen(),
    ),
    GoRoute(
      path: accountDeletionRoutePath,
      builder: (context, state) => const AccountDeletionScreen(),
    ),
  ],
);
