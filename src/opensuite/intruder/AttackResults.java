package opensuite.intruder;

/** What an attack is told to as it runs: a window, or a list the Web App shows. Called on the attack's threads. */
public interface AttackResults {
    /** How many requests the attack will send. */
    void setTotal(int total);
    void addResult(ResultsWindow.Result r);
    /** How a chain of requests ended. */
    void note(String how);
    /** The attack paused itself at this request. */
    void autoPaused(int number);
    void finished();
}
