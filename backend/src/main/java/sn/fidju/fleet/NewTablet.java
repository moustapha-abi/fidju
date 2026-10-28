package sn.fidju.fleet;

/**
 * Enregistrement d'une tablette, non associée (schéma {@code TabletCreate} du contrat).
 *
 * @param appVersion facultatif ({@code null})
 */
public record NewTablet(String imei, String model, String simNumber, String appVersion) {}
