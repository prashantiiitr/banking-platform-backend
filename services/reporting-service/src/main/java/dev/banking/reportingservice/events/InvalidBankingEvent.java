package dev.banking.reportingservice.events;

class InvalidBankingEvent extends RuntimeException {
    InvalidBankingEvent() { super("Unsupported or malformed banking event"); }
}
