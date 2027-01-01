# SSH (Secure Shell)

🔙 [Back to Developer Tools](README.md)

- An **application-layer** protocol for secure remote login.
- Replaces unprotected tools:
  - login: [telnet](https://www.ssh.com/ssh/telnet), `rlogin`
  - file copy: [FTP](https://www.ssh.com/ssh/ftp/), `rcp`
- **Client-server**
  - The client connects to the SSH server.
  - The client uses public-key cryptography to verify the server's identity.
  - All data after that is protected with symmetric encryption and hashing.
  - The server listens on **TCP port 22** by default.

  <img src="images/ssh.png"/>

## First connection to a host

- You are shown the host's public key fingerprint and asked to confirm.

  ```bash
  The authenticity of host 'sample.ssh.com' cannot be established.
   DSA key fingerprint is 01:23:45:67:89:ab:cd:ef:ff:fe:dc:ba:98:76:54:32:10.
   Are you sure you want to continue connecting (yes/no)?
  ```

- Answer *yes*:
  - the session continues
  - the host key is saved in `~/.ssh/known_hosts`
  - later connections need no approval; the saved key authenticates the host

## SSH keys

- A public/private key pair is safer than user name and password.
  - The public key goes on the server.
  - The private key **should** stay on your own machine.
  - The server can check that you hold the private key matching the public key it has.
- **Biggest threat: poor key management**
  - Without central **creation, rotation and removal** of keys, an organisation loses control of who can access what, and when.
  - Worst with automated application-to-application processes.

## Implementations

- **OpenSSH**
  - Open source; the most common on Linux, Unix, BSD and macOS.
- **PuTTY**
  - Open source; Windows, macOS, Unix/BSD.
  - Originally written for Windows, and long a top choice there.
- **Main utilities**
  - `ssh`: secure login and a secure shell on the remote host (commands and output are protected)
  - `scp`: secure copy
  - `slogin`: an older name for secure login

## SSH tunneling (port forwarding)

- Opens a secure tunnel between a local host and a remote host.
- Redirects traffic to a chosen port and address, so a service on one machine is reachable by applications on the other.
- **Example:** a Jupyter notebook running on a machine called ADA.

  ```bash
  ssh -L 8888:localhost:8888 user@ada    # run on your own machine
  ```

  - Your machine's port 8888 now leads to the notebook.
  - The `localhost` in the command is read **on ADA**, so it means ADA itself.
- **Risk**
  - Useful to IT administrators and attackers alike: tunnels can cross a firewall undetected.
  - Tools exist to block unauthorised tunnels through a corporate firewall.
