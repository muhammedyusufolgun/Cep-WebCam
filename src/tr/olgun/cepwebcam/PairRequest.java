package tr.olgun.cepwebcam;

import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A connection approval expires and can only be answered once. */
final class PairRequest {
    final InetAddress peer;
    private final AtomicBoolean answered=new AtomicBoolean();
    private final CountDownLatch decision=new CountDownLatch(1);
    private volatile boolean accepted;
    PairRequest(InetAddress peer){this.peer=peer;}
    boolean pending(){return !answered.get();}
    void finish(boolean approve){
        if(answered.compareAndSet(false,true)){accepted=approve;decision.countDown();}
    }
    boolean await() throws InterruptedException{
        if(!decision.await(25,TimeUnit.SECONDS)){finish(false);return false;}
        return accepted;
    }
}

