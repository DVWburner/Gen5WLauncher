package com.gen5w.launcher;

public final class HomeRequestsTest {
    public static void main(String[] args) {
        assert HomeRequests.begin(5000);
        assert !HomeRequests.begin(5001);
        assert !HomeRequests.begin(5599);
        assert HomeRequests.begin(5600);  // Lost launch, bounded retry.
        HomeRequests.clear();            // Resume or failed start.
        assert HomeRequests.begin(5601);
        assert !HomeRequests.begin(5602);
        HomeRequests.clear();
        assert HomeRequests.begin(5603);
        System.out.println("Home request suppression, timeout and immediate retry OK");
    }
}
