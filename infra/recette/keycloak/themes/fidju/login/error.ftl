<#-- Page d'erreur. Pour un téléphone de chauffeur, un texte fixe : aucun détail du serveur, rien qui dise si un compte existe. -->
<#import "template.ftl" as layout>
<#import "commun.ftl" as fj>
<@layout.registrationLayout displayMessage=false; section>
    <#if section = "header">
        ${msg("fjTitreErreur")}
    <#elseif section = "form">
        <div id="kc-error-message">
            <#if fj.estChauffeur()>
                <p class="fj-explication">${msg("fjErreurChauffeur")}</p>
                <div class="fj-actions">
                    <a id="loginRestartLink" class="fj-bouton fj-bouton-primaire" href="${url.loginRestartFlowUrl}">${msg("fjReessayer")}</a>
                </div>
            <#else>
                <p class="fj-explication">${kcSanitize(message.summary)?no_esc}</p>
                <#if traceId??>
                    <p class="fj-explication" id="traceId">${msg("traceIdSupportMessage", traceId)}</p>
                </#if>
                <#if !skipLink?? && client?? && client.baseUrl?has_content>
                    <p><a id="backToApplication" class="fj-lien" href="${client.baseUrl}">${msg("backToApplication")}</a></p>
                </#if>
            </#if>
        </div>
    </#if>
</@layout.registrationLayout>
