<#import "template.ftl" as layout>
<@layout.registrationLayout; section>
    <#if section = "header">
        ${msg("fjTitreExpire")}
    <#elseif section = "form">
        <p class="fj-explication">${msg("fjExpire")}</p>
        <div class="fj-actions">
            <a id="loginRestartLink" class="fj-bouton fj-bouton-primaire" href="${url.loginRestartFlowUrl}">${msg("fjRecommencer")}</a>
        </div>
    </#if>
</@layout.registrationLayout>
