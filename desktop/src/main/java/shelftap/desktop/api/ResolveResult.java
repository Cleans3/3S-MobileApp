package shelftap.desktop.api;

/** Answer of {@code POST /api/desk/tickets/{ticketId}/resolve}: what was charged, and whether the copy is now held. */
public record ResolveResult(Ticket ticket, Fine charge, Fine overdueFine, boolean held, HeldFor heldFor) {
}
