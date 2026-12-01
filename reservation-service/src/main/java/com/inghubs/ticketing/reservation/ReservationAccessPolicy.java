package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.security.UserPrincipal;
import org.springframework.security.access.AccessDeniedException;

/** A reservation may be managed only by the customer who made it, or by an admin. */
final class ReservationAccessPolicy {

    private ReservationAccessPolicy() {}

    static void requireOwnerOrAdmin(Reservation reservation, UserPrincipal principal) {
        if (!principal.isAdmin() && !reservation.isOwnedBy(principal.id())) {
            throw new AccessDeniedException("You can only manage your own reservations.");
        }
    }
}
