Gen5W ICE / Turbo / N-Series Engine Telemetry Diagnostic USB Tool
=================================================================

This 100% READ-ONLY diagnostic script discovers every gas / ICE / turbo / N-mode
OEM Binder service, framework manager, read-only getter, HSCAN signal, and live
engine callback (RPM, oil temp, coolant temp, boost/torque/power, G-force, fuel,
gear, drive mode) available on your Hyundai / Kia / Genesis Gen5W head unit.

SAFETY GUARANTEE:
- 100% READ-ONLY: Does NOT install anything permanently and does NOT modify
  /system, /data, vehicle settings, or ECU/CAN states.
- Invokes ONLY safe read-only getters (never setters, resets, or commands).
- Captures ~7 seconds of live callbacks and attempts to unregister every
  acknowledged listener in a finally block before exiting (check RUN_STATUS.txt
  and callbacks.txt for registration/unregister acknowledgments).
- Finishes automatically in ~12-15 seconds.

HOW TO USE
----------
1. Format a USB flash drive as FAT32 or exFAT.
2. Extract ALL files from this ZIP directly onto the ROOT of the USB drive so
   the root of your USB drive looks like:
     USB_DRIVE/
       NEMESIS.data
       NEMESIS.sh
       ice-probe.jar
       README.txt

3. Start the car with the ENGINE RUNNING (idling in Park / Neutral is ideal!)
   so live RPM, oil temperature, coolant temperature, boost/vacuum, fuel, and
   drive mode telemetry are actively broadcasting.
   (Optional: if your car has an N-Mode / Performance Gauges screen, opening it
   briefly or having the engine warmed up for 1-2 minutes helps oil/coolant
   temperatures show non-zero readings.)

4. Note down what your cluster / gauges currently show (if visible):
   - Engine RPM (e.g. ~800-1000 rpm)
   - Oil temperature & Coolant temperature (and unit: F or C)
   - Boost / Torque / Power (if shown)
   - Fuel level / Range / Current Drive Mode

5. Plug the USB drive into the car's main USB data port.
6. When NEMESIS prompts to execute the USB package, confirm/run it and wait
   about 15 seconds until it finishes.
7. Unplug the USB drive. You will find a new folder on the USB drive named:
     gen5w-ice-probe-YYYYMMDD-HHMMSS/
   Check RUN_STATUS.txt inside (it reports Result: PROCESS_RETURNED or
   REVIEW_REQUIRED), zip up that folder (along with your car model/year and the
   live gauge numbers you noted), and share it!
