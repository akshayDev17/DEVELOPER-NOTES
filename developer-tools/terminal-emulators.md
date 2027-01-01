# Terminal Emulator

🔙 [Back to Developer Tools](README.md)

- The terminal we are used to is a **terminal emulator**.
- It is **not** the same thing as the command line it shows.
  - The two terms are often used interchangeably, but shouldn't be.
- Before terminals, people used a mainframe design (like a Unix system) through a **teletype machine (TTY)**.

## Teletype machine

- Sent frequency-shift-keyed tones over a transmission line.
  - The tones carried text encoded in simple binary.
- These systems led to the **ASCII** encoding used for text files.
- The **VT100** was one of the most popular terminals.
  - Many terminal packages now imitate it in code.
  - VT100-class machines were, ironically, emulating teletypes.
- **PTY (pseudo-terminal)**
  - A pair of endpoints, master and slave.
    - Master side: obtained from `ptmx`.
    - Slave side: a `pts` device.
  - Lets software such as SSH or a GUI terminal offer a terminal-like interface.
- **See it:** in a GUI terminal, type `w` and press enter.

  ```bash
   19:32:57 up  9:04,  4 users,  load average: 0.85, 0.85, 0.71
  USER     TTY      FROM             LOGIN@   IDLE   JCPU   PCPU WHAT
  laferrar tty7     :0               10:31    9:03m 19:33   0.58s /sbin/upstart --user
  laferrar pts/5    :0               10:36    1:12m  0.53s  0.53s /bin/bash
  laferrar pts/7    :0               13:00    6:31m  1:38  30.04s /usr/bin/python /usr/bin/terminator
  laferrar pts/8    :0               18:47    1.00s  1:11   0.00s w
  ```

  - Your latest command came from a `pts`: the slave side of the pair the terminal program drives.

## Virtual console

- On BSD and Linux: `Ctrl+Alt+F2`.
- Emulates a full console (keyboard and display) with the same old protocols a physical terminal used.
- All these terms have become intertwined, and now loosely mean "command line environment".
