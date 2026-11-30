<#-- Gabarit commun des pages de connexion du thème FIDJU (issue #294, ADR 0055 décision 3).
     Sans aucun script ni style en ligne, sans gestionnaire d'événement dans les balises : la politique
     CSP du royaume (script-src, style-src) les refuse. Une feuille de style et un script, servis par Keycloak.
     Aucune ressource externe : police, images et icônes sont dans resources/. -->
<#import "commun.ftl" as fj>
<#macro registrationLayout bodyClass="" displayInfo=false displayMessage=true displayRequiredFields=false>
<!DOCTYPE html>
<html lang="fr" class="${properties.kcHtmlClass!}">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <meta name="robots" content="noindex, nofollow">
    <title>${msg("fjTitreSite")}</title>
    <link rel="icon" type="image/svg+xml" href="${url.resourcesPath}/img/favicon.svg">
    <link rel="stylesheet" href="${url.resourcesPath}/css/fidju.css">
    <script src="${url.resourcesPath}/js/fidju.js" defer></script>
</head>
<body class="${properties.kcBodyClass!} <#if fj.estChauffeur()>fj-chauffeur<#else>fj-service</#if>" data-page-id="login-${pageId}">
<main class="fj-page">
    <#if !fj.estChauffeur()>
        <header class="fj-entete">
            <img class="fj-logo" src="${url.resourcesPath}/img/logo-fidju-entete.webp"
                 srcset="${url.resourcesPath}/img/logo-fidju-entete-2x.webp 2x" alt="${msg("fjLogoAlt")}" height="48">
        </header>
    </#if>
    <h1 id="kc-page-title" class="fj-titre"><#nested "header"></h1>
    <#if auth?has_content && auth.showUsername() && !auth.showResetCredentials() && !fj.estChauffeur()>
        <#nested "show-username">
        <p id="kc-username" class="fj-compte">
            <span id="kc-attempted-username">${auth.attemptedUsername}</span>
            <a id="reset-login" class="fj-lien" href="${url.loginRestartFlowUrl}">${msg("restartLoginTooltip")}</a>
        </p>
    </#if>
    <#-- Message de Keycloak (information, succès, avertissement, erreur). Les pages de connexion en affichent un seul, neutre, par leur propre gabarit. -->
    <#if displayMessage && message?has_content && (message.type != 'warning' || !isAppInitiatedAction??)>
        <p class="fj-message fj-message-${message.type}" role="<#if message.type = 'error'>alert<#else>status</#if>">
            <span class="fj-ic fj-ic-info" aria-hidden="true"></span>
            <span class="fj-message-texte">${kcSanitize(message.summary)?no_esc}</span>
        </p>
    </#if>

    <#nested "form">

    <#if auth?has_content && auth.showTryAnotherWayLink()>
        <form id="kc-select-try-another-way-form" action="${url.loginAction}" method="post">
            <input type="hidden" name="tryAnotherWay" value="on">
            <button type="submit" id="try-another-way" class="fj-lien">${msg("doTryAnotherWay")}</button>
        </form>
    </#if>

    <#nested "socialProviders">

    <#if displayInfo>
        <div id="kc-info" class="fj-info">
            <#nested "info">
        </div>
    </#if>
</main>
</body>
</html>
</#macro>
