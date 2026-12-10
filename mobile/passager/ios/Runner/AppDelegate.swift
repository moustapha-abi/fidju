import Flutter
import UIKit

@main
@objc class AppDelegate: FlutterAppDelegate, FlutterImplicitEngineDelegate {
  override func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
  ) -> Bool {
    excludeApplicationSupportFromBackup()
    return super.application(application, didFinishLaunchingWithOptions: launchOptions)
  }

  /// Exclut le dossier Application Support (cache de la carte, repères) de la sauvegarde iCloud.
  private func excludeApplicationSupportFromBackup() {
    let fileManager = FileManager.default
    guard var url = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return }
    do {
      try fileManager.createDirectory(at: url, withIntermediateDirectories: true)
      var values = URLResourceValues()
      values.isExcludedFromBackup = true
      try url.setResourceValues(values)
    } catch {
      // Aucun journal : le chemin et l'erreur n'ont pas à être écrits.
    }
  }

  /// Canal « excludeFromBackup » : exclut un fichier ou un dossier de Application Support de la sauvegarde iCloud.
  private func registerBackupChannel(messenger: FlutterBinaryMessenger) {
    let channel = FlutterMethodChannel(name: "sn.fidju.passager/backup", binaryMessenger: messenger)
    channel.setMethodCallHandler { call, result in
      guard call.method == "excludeFromBackup",
        let arguments = call.arguments as? [String: Any],
        let path = arguments["path"] as? String
      else {
        result(FlutterMethodNotImplemented)
        return
      }
      let fileManager = FileManager.default
      guard let support = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first,
        URL(fileURLWithPath: path).standardizedFileURL.path.hasPrefix(support.standardizedFileURL.path)
      else {
        result(FlutterError(code: "OUTSIDE_SUPPORT", message: nil, details: nil))
        return
      }
      guard fileManager.fileExists(atPath: path) else {
        result(false)
        return
      }
      do {
        var url = URL(fileURLWithPath: path)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try url.setResourceValues(values)
        result(true)
      } catch {
        result(FlutterError(code: "EXCLUDE_FAILED", message: nil, details: nil))
      }
    }
  }

  func didInitializeImplicitFlutterEngine(_ engineBridge: FlutterImplicitEngineBridge) {
    GeneratedPluginRegistrant.register(with: engineBridge.pluginRegistry)
    registerBackupChannel(messenger: engineBridge.applicationRegistrar.messenger())
  }
}
