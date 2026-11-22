package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import sn.fidju.ride.RideStatus;

/** Textes des notifications push des étapes : trois statuts, français, aucune donnée personnelle. */
class RideStepTextsTests {

    private final RideStepTexts texts = new RideStepTexts();

    @Test
    void onlyTheThreeStepsHaveATextAndEveryOtherStatusHasNone() {
        Set<RideStatus> notified = EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.TERMINEE);
        for (RideStatus status : RideStatus.values()) {
            assertThat(texts.forStatus(status).isPresent()).as(status.name()).isEqualTo(notified.contains(status));
            assertThat(RideStepTexts.notifies(status)).as(status.name()).isEqualTo(notified.contains(status));
        }
    }

    @Test
    void theTextsAreTheOnesReviewedByDesign() {
        assertThat(texts.forStatus(RideStatus.ACCEPTEE).orElseThrow())
                .isEqualTo(new RideStepTexts.Text("Course acceptée", "Un chauffeur a accepté votre course."));
        assertThat(texts.forStatus(RideStatus.SUR_PLACE).orElseThrow())
                .isEqualTo(new RideStepTexts.Text("Votre tricycle est là", "Le chauffeur vous attend."));
        assertThat(texts.forStatus(RideStatus.TERMINEE).orElseThrow())
                .isEqualTo(new RideStepTexts.Text("Course terminée", "Merci d'avoir choisi FIDJU."));
    }

    @Test
    void theTextsHaveNoDigitAndNoPlaceholder() {
        for (RideStatus status : EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.TERMINEE)) {
            RideStepTexts.Text text = texts.forStatus(status).orElseThrow();
            assertThat(text.title() + text.body()).doesNotContainPattern("[0-9{}%$]");
        }
    }
}
