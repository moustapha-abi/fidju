import 'dart:io';

/// Fichier présent quand la demande d'autorisation des notifications a déjà été affichée.
/// Dossier « Application Support » : supprimé avec l'app, sans donnée personnelle.
const String notificationPromptFileName = 'fidju_notification_prompt.v1';

/// Mémoire de la demande d'autorisation. Android rapporte « refusée » aussi bien avant toute
/// demande qu'après un refus : sans elle, l'app redemanderait à chaque démarrage.
abstract interface class NotificationPromptStore {
  Future<bool> wasAsked();

  Future<void> markAsked();
}

/// [NotificationPromptStore] dans un fichier.
class FileNotificationPromptStore implements NotificationPromptStore {
  const FileNotificationPromptStore(this.directory);

  final Future<Directory> Function() directory;

  Future<File> _file() async {
    final Directory dir = await directory();
    return File('${dir.path}${Platform.pathSeparator}$notificationPromptFileName');
  }

  @override
  Future<bool> wasAsked() async => (await _file()).exists();

  @override
  Future<void> markAsked() async {
    final File file = await _file();
    await file.parent.create(recursive: true);
    await file.writeAsString('1', flush: true);
  }
}
