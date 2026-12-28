Gen5W Sensor & Telemetry Diagnostic USB Tool
============================================

This read-only diagnostic script collects the exact OEM Binder service methods,
Cluster battery callbacks, and raw CAN / TPMS frames from your head unit so
Gen5WLauncher can add support for your specific car model. It does NOT modify
anything on your car.

HOW TO USE
----------
1. Format a USB flash drive as FAT32 or exFAT.
2. Extract ALL files from this ZIP directly onto the ROOT of the USB drive so
   the root of your USB drive looks like:
     USB_DRIVE/
       NEMESIS.data
       NEMESIS.sh
       sensor-diag.jar
       README.txt

3. IMPORTANT FOR TIRE PRESSURE (TPMS):
   Turn the car ON (READY mode) and drive for 1-2 minutes first so the wheel
   TPMS sensors wake up and start broadcasting PSI (while parked overnight,
   TPMS sensors sleep and transmit 0). Once awake, park safely while keeping
   the car ON (READY) — do NOT turn the car off yet.

4. Note down what your dashboard cluster currently shows (if visible):
   - Front Left / Front Right / Rear Left / Rear Right tire pressures (and unit: psi, kPa, or bar)
   - Outside temp & battery temp (if shown)

5. Plug the USB drive into the car's main USB data port.
6. When NEMESIS prompts to execute the USB package, confirm/run it and wait
   about 12-15 seconds until it finishes.
7. Unplug the USB drive. You will find a new folder on the USB drive named:
     gen5w-sensor-diag-YYYYMMDD-HHMMSS/
   Zip up that folder (along with your car model/year and the cluster PSI values
   you noted) and share it!
