import 'package:uuid/uuid.dart';

/// Clé d'idempotence : un UUID v4 généré une fois par action métier et gardé
/// tel quel à chaque renvoi (ADR 0015, point 4 ; contrat, section « Idempotence »).
abstract final class IdempotencyKey {
  static const Uuid _uuid = Uuid();

  static final RegExp _uuidV4 = RegExp(
    r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$',
  );

  /// Génère une nouvelle clé (UUID v4, minuscules).
  static String generate() => _uuid.v4();

  /// Vrai si [value] est un UUID v4 en minuscules.
  static bool isValid(String value) => _uuidV4.hasMatch(value);
}
