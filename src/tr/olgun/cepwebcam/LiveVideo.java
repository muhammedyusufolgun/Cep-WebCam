package tr.olgun.cepwebcam;

/** Live-video policy: bounded one-element queues and a responsive, HD-preserving JPEG budget. */
final class LiveVideo {
    static final int MAX_FPS=30, MIN_FPS=15, MAX_QUALITY=78, MIN_QUALITY=48, JPEG_KBPS=12000;
    // A single waiting frame replaces its predecessor; an in-flight frame is never mutated.
    static final class Latest<T> {
        private T value;
        private boolean closed;
        synchronized T offer(T next) {
            if(closed)return next;
            T dropped=value;value=next;notifyAll();return dropped;
        }
        synchronized T poll(){T next=value;value=null;return next;}
        synchronized T take() throws InterruptedException {
            while(value==null&&!closed)wait();
            return poll();
        }
        synchronized T close(){closed=true;notifyAll();return poll();}
    }
    static final class AdaptiveJpeg {
        private volatile int fps=MAX_FPS;
        private int quality=MAX_QUALITY, healthy;
        int fps(){return fps;}
        int quality(){return quality;}
        void observe(int bytes,long sendNanos){
            long period=1_000_000_000L/fps;
            int target=JPEG_KBPS*1000/8/fps;
            boolean slow=sendNanos>period;
            if(bytes>target*1.15||slow){
                healthy=0;
                if(quality>MIN_QUALITY)quality=Math.max(MIN_QUALITY,quality-(slow?5:3));
                else fps=Math.max(MIN_FPS,fps-3);
            }else if(bytes<target*.78&&sendNanos<period/2){
                // Recover slowly to prevent image quality/rate oscillation.
                if(++healthy>=15){
                    healthy=0;
                    if(fps<MAX_FPS)fps=Math.min(MAX_FPS,fps+3);
                    else quality=Math.min(MAX_QUALITY,quality+1);
                }
            }else healthy=0;
        }
    }
    /** Allow the next sensor frame near its deadline; never accumulate rate-control debt. */
    static final class FrameClock {
        private long deadline;
        boolean accept(long now,int fps){
            long period=1_000_000_000L/fps;
            if(deadline!=0&&now+2_000_000L<deadline)return false;
            if(deadline==0||now-deadline>period)deadline=now+period;
            else deadline+=period;
            return true;
        }
    }
}
