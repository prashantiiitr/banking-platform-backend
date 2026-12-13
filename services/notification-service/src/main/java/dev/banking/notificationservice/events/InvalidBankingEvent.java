package dev.banking.notificationservice.events;

class InvalidBankingEvent extends RuntimeException {
    InvalidBankingEvent() { super("Unsupported or malformed banking event"); }
}
