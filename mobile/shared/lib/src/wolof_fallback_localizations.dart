import 'package:flutter/cupertino.dart' show CupertinoLocalizations;
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';

/// Repli des textes du framework Flutter quand l'application est en wolof.
///
/// Flutter ne fournit pas de traduction wolof pour ses propres textes
/// (boutons système, info-bulles, annonces d'accessibilité). Sans ces
/// délégués, un écran en wolof échoue dès qu'un composant Material ou
/// Cupertino demande ses textes. Les délégués ci-dessous chargent alors les
/// textes français du framework ; les textes propres à FIDJU restent en
/// wolof, puisqu'ils viennent des fichiers ARB de chaque application.
abstract final class WolofFallbackLocalizations {
  /// Langue des textes du framework affichés à la place du wolof.
  static const Locale frameworkLocale = Locale('fr');

  /// Délégués à ajouter aux `localizationsDelegates` de l'application.
  static const List<LocalizationsDelegate<dynamic>> delegates = <LocalizationsDelegate<dynamic>>[
    _WolofMaterialLocalizationsDelegate(),
    _WolofCupertinoLocalizationsDelegate(),
    _WolofWidgetsLocalizationsDelegate(),
  ];
}

bool _isWolof(Locale locale) => locale.languageCode == 'wo';

class _WolofMaterialLocalizationsDelegate extends LocalizationsDelegate<MaterialLocalizations> {
  const _WolofMaterialLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) => _isWolof(locale);

  @override
  Future<MaterialLocalizations> load(Locale locale) =>
      GlobalMaterialLocalizations.delegate.load(WolofFallbackLocalizations.frameworkLocale);

  @override
  bool shouldReload(_WolofMaterialLocalizationsDelegate old) => false;
}

class _WolofCupertinoLocalizationsDelegate extends LocalizationsDelegate<CupertinoLocalizations> {
  const _WolofCupertinoLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) => _isWolof(locale);

  @override
  Future<CupertinoLocalizations> load(Locale locale) =>
      GlobalCupertinoLocalizations.delegate.load(WolofFallbackLocalizations.frameworkLocale);

  @override
  bool shouldReload(_WolofCupertinoLocalizationsDelegate old) => false;
}

class _WolofWidgetsLocalizationsDelegate extends LocalizationsDelegate<WidgetsLocalizations> {
  const _WolofWidgetsLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) => _isWolof(locale);

  @override
  Future<WidgetsLocalizations> load(Locale locale) =>
      GlobalWidgetsLocalizations.delegate.load(WolofFallbackLocalizations.frameworkLocale);

  @override
  bool shouldReload(_WolofWidgetsLocalizationsDelegate old) => false;
}
