package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lecture cohérente du journal d'une course ({@code listRideEvents}) : la course (motif d'annulation, V13) et son journal
 * (V10) sont lus par deux requêtes. Sous {@code READ COMMITTED}, une annulation validée entre les deux ferait servir
 * l'événement vers {@code ANNULEE} sans son motif ; la transaction est donc en {@code REPEATABLE READ}, en lecture
 * seule, pour que les deux requêtes voient le même instantané.
 */
class RideEventsTransactionTests {

    @Test
    void theCourseAndItsJournalAreReadFromOneSnapshot() throws NoSuchMethodException {
        Method listEvents = RideService.class.getMethod(
                "listEvents", UUID.class, RideReader.class, String.class, Integer.class);

        Transactional transactional = AnnotatedElementUtils.findMergedAnnotation(listEvents, Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.readOnly()).isTrue();
        assertThat(transactional.isolation()).isEqualTo(Isolation.REPEATABLE_READ);
    }
}
