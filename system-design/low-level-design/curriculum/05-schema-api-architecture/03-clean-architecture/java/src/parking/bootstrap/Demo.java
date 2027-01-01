package parking.bootstrap;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import parking.api.ApiResponse;
import parking.api.Dtos;
import parking.infrastructure.ManualClock;

/** One scripted day, driven through the real controller and queue adapter. Returns a transcript to compare. */
public final class Demo {
    private Demo() {}

    public static List<String> transcript(Wiring.ParkingApp app, ManualClock clock) {
        List<String> out = new ArrayList<>();
        var api = app.controller();

        out.add("park  ka01ab1234 car   -> " + show(api.park(new Dtos.ParkRequest("ka01ab1234", "car"))));
        out.add("park  KA01AB1234 CAR   -> " + show(api.park(new Dtos.ParkRequest("KA01AB1234", "CAR"))));
        out.add("park  MH12XY9999 CAR   -> " + show(api.park(new Dtos.ParkRequest("MH12XY9999", "CAR"))));
        out.add("park  DL3CAB0001 CAR   -> " + show(api.park(new Dtos.ParkRequest("DL3CAB0001", "CAR"))));
        out.add("park  (blank) (blank)  -> " + show(api.park(new Dtos.ParkRequest(" ", null))));
        out.add("park  '!!' CAR         -> " + show(api.park(new Dtos.ParkRequest("!!", "CAR"))));
        out.add("park  KA01AB1234 SEGWAY -> " + show(api.park(new Dtos.ParkRequest("KA01AB1234", "SEGWAY"))));

        clock.advance(Duration.ofMinutes(125));
        out.add("exit  T-1 after 125min -> " + show(api.exit(new Dtos.ExitRequest("T-1"))));
        out.add("exit  T-1 again        -> " + show(api.exit(new Dtos.ExitRequest("T-1"))));
        out.add("exit  T-99             -> " + show(api.exit(new Dtos.ExitRequest("T-99"))));
        out.add("park  DL3CAB0001 CAR   -> " + show(api.park(new Dtos.ParkRequest("DL3CAB0001", "CAR"))));

        out.add("queue ENTER|KA02ZZ0002|BIKE -> " + app.queue().handle("ENTER|KA02ZZ0002|BIKE"));
        out.add("queue (redelivered)         -> " + app.queue().handle("ENTER|KA02ZZ0002|BIKE"));
        out.add("queue ENTER|??|BIKE         -> " + app.queue().handle("ENTER|??|BIKE"));
        out.add("queue garbage               -> " + app.queue().handle("hello"));
        return out;
    }

    private static String show(ApiResponse<?> response) { return response.status() + " " + response.body(); }
}
