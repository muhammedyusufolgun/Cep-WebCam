package tr.olgun.cepwebcam;
import java.util.Arrays;

public final class CoreTest {
 static void check(boolean state,String msg){if(!state)throw new AssertionError(msg);}
 public static void main(String[] args)throws Exception{
   byte[] src={0,1,2,3,4,5,6,7, 10,11,12,13};
   check(Arrays.equals(Nv21.transform(src,4,2,90,false,null),new byte[]{4,0,5,1,6,2,7,3,10,11,12,13}),"90");
   check(Arrays.equals(Nv21.transform(src,4,2,180,false,null),new byte[]{7,6,5,4,3,2,1,0,12,13,10,11}),"180");
   check(Arrays.equals(Nv21.transform(src,4,2,270,false,null),new byte[]{3,7,2,6,1,5,0,4,12,13,10,11}),"270");
   check(Arrays.equals(Nv21.transform(src,4,2,0,true,null),new byte[]{3,2,1,0,7,6,5,4,12,13,10,11}),"mirror");
   check(Arrays.equals(Nv21.resizeCrop(src,4,2,2,2,null),new byte[]{0,1,4,5,10,11}),"even centered NV21 crop");
   byte[] maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{1,0,1,0},2,2,null);
   check(Arrays.equals(maskImage,new byte[]{0,1,16,16,4,5,16,16,10,11,(byte)128,(byte)128}),"person only masked Y and UV");
   byte[] replacement=new byte[12];Arrays.fill(replacement,(byte)55);maskImage=src.clone();
   BackgroundMask.apply(maskImage,4,2,new float[]{1,0,1,0},2,2,replacement);
   check(maskImage[0]==0&&maskImage[2]==55&&maskImage[10]==55,"custom background");
   BackgroundMask.apply(maskImage,4,2,null,2,2,replacement);check(maskImage[0]==16&&maskImage[8]==(byte)128,"failed mask black");
   byte[] gray=src.clone();BackgroundMask.grayscale(gray,4,2);
   check(Arrays.equals(Arrays.copyOf(gray,8),Arrays.copyOf(src,8)),"grayscale preserves luminance");
   check((gray[8]&255)==128&&(gray[11]&255)==128,"grayscale neutral chroma");
   UsbPolicy.State none=UsbPolicy.State.DETACHED,setup=UsbPolicy.State.SETUP_REQUIRED,ready=UsbPolicy.State.READY,unknown=UsbPolicy.State.UNKNOWN,starting=UsbPolicy.State.NEGOTIATING;
   check(UsbPolicy.classify(false,false,false,false)==unknown,"unreported state not falsely ready");
   check(UsbPolicy.classify(true,false,true,true)==none,"unplugged even with stored webcam function");
   check(UsbPolicy.classify(true,true,true,false)==setup,"file transfer/data connection is not a camera");
   check(UsbPolicy.classify(true,true,false,false)==setup,"unconfigured connection is not a camera");
   check(UsbPolicy.classify(true,true,false,true)==starting,"UVC negotiation not ready");
   check(UsbPolicy.classify(true,true,true,true)==ready,"confirmed USB webcam function");
   for(UsbPolicy.State state:new UsbPolicy.State[]{setup,starting,ready}){
       check(UsbPolicy.attached(state),"attachment releases camera");
       check(!UsbPolicy.previewAllowed(state)&&!UsbPolicy.previewAutoStart(state),"no camera competition");
   }
   check(UsbPolicy.previewAllowed(none)&&UsbPolicy.previewAutoStart(none),"detached local camera");
   check(UsbPolicy.previewAllowed(unknown)&&!UsbPolicy.previewAutoStart(unknown),"unknown is manual preview only");
   UsbPolicy.SetupGate gate=new UsbPolicy.SetupGate();
   gate.observe(setup,100);
   check(!gate.shouldOffer(setup,false,false),"no background launch");
   check(!gate.shouldOffer(setup,true,true),"wait until camera released");
   check(!gate.shouldOffer(ready,true,false)&&!gate.shouldOffer(starting,true,false),"no settings when webcam selected");
   check(gate.shouldOffer(setup,true,false),"one foreground setup handoff");
   check(!gate.shouldOffer(setup,true,false),"no loop after settings");
   gate.observe(none,200);gate.observe(setup,400);
   check(!gate.shouldOffer(setup,true,false),"transient USB reenumeration cannot repeat setup");
   gate.observe(none,500);gate.observe(none,2001);
   check(gate.stableDetached(2001),"stable physical unplug confirmed");
   gate.observe(setup,2500);check(gate.shouldOffer(setup,true,false),"new cable insertion prompts again");
   gate.manualOffer();check(!gate.shouldOffer(setup,true,false),"manual setup suppresses automatic launch");
   System.out.println("PASS: direct USB webcam states, no false ready, camera release before negotiation, single setup handoff, stable disconnect and image transforms/masks.");
 }
}
