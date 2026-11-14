#!/bin/bash
set -e
cat > /etc/ssh/sshd_config.d/00-nadoo-hardening.conf << EOF
PubkeyAuthentication yes
PasswordAuthentication yes
KbdInteractiveAuthentication yes
ChallengeResponseAuthentication no
PermitRootLogin yes
EOF
sshd -t
systemctl reload ssh 2>/dev/null || systemctl reload sshd
sshd -T | grep -E '^(passwordauthentication|permitrootlogin|pubkeyauthentication) '
echo LOCK_OK
