package dev.banking.bankingcore.accounts;

public class BankingFailure extends RuntimeException {
    private final int status;
    public BankingFailure(int status, String message) { super(message); this.status = status; }
    public int status() { return status; }
}
