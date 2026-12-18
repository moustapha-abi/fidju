package sn.fidju.account;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestBuilder;

/**
 * Appel de {@code requestOtp} par MockMvc jusqu'à sa vraie réponse. Une demande qui attend sa durée minimale rend la
 * main au conteneur (réponse asynchrone, réserve R5, issue #516) : {@code MockMvc.perform} rend alors la main avant la
 * réponse. Ce double attend le résultat (plafond de 60 s, bien au-delà des minimums d'essai), puis rejoue la requête en
 * répartition {@code ASYNC}, comme le ferait le conteneur ; la chaîne de sécurité est donc parcourue une seconde fois,
 * comme en production. Une réponse déjà rendue (rejeu, 409, refus du filtre, sans attente) est rendue telle quelle.
 */
final class OtpAsync {

    /** Plafond d'attente du résultat asynchrone. */
    static final long WAIT_MILLIS = 60_000;

    private OtpAsync() {}

    static ResultActions perform(MockMvc mvc, RequestBuilder request) throws Exception {
        ResultActions started = mvc.perform(request);
        MvcResult result = started.andReturn();
        if (!result.getRequest().isAsyncStarted()) {
            return started;
        }
        result.getAsyncResult(WAIT_MILLIS);
        return mvc.perform(asyncDispatch(result));
    }
}
