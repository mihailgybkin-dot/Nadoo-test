#!/bin/bash
set -e
install -d -m 700 /root/.ssh
touch /root/.ssh/authorized_keys
chmod 600 /root/.ssh/authorized_keys
PUB=$(cat /root/nadoo-ssh.pub)
grep -qxF "$PUB" /root/.ssh/authorized_keys || printf '%s\n' "$PUB" >> /root/.ssh/authorized_keys
id nadoo >/dev/null 2>&1 || useradd -m -s /bin/bash nadoo
usermod -aG sudo nadoo
install -d -m 700 -o nadoo -g nadoo /home/nadoo/.ssh
cp /root/.ssh/authorized_keys /home/nadoo/.ssh/authorized_keys
chown nadoo:nadoo /home/nadoo/.ssh/authorized_keys
chmod 600 /home/nadoo/.ssh/authorized_keys
printf '%s\n' 'nadoo ALL=(ALL) NOPASSWD:ALL' > /etc/sudoers.d/nadoo
chmod 440 /etc/sudoers.d/nadoo
visudo -cf /etc/sudoers.d/nadoo
chpasswd < /root/nadoo-ssh-pw.txt
rm -f /root/nadoo-ssh-pw.txt /root/nadoo-ssh.pub
echo INSTALL_OK
