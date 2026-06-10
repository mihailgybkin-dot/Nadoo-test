/* Prints ASCII QR for LAN URL (works without TTY — avoids qrcode-terminal CLI stdin wait). */
const os = require('os')
const qrcode = require('qrcode-terminal')

function pickLanIPv4() {
  const nets = os.networkInterfaces()
  /** @type {{ ip: string, rank: number }[]} */
  const ips = []

  for (const infos of Object.values(nets)) {
    for (const info of infos || []) {
      if (!info || info.family !== 'IPv4' || info.internal) continue
      const ip = info.address
      if (!ip || ip.startsWith('127.') || ip.startsWith('169.254.')) continue

      let rank = 3
      if (ip.startsWith('192.168.')) rank = 0
      else if (ip.startsWith('10.')) rank = 1
      else if (/^172\.(1[6-9]|2\d|3[0-1])\./.test(ip)) rank = 2

      ips.push({ ip, rank })
    }
  }

  ips.sort((a, b) => a.rank - b.rank || a.ip.localeCompare(b.ip))
  return ips[0]?.ip || null
}

const urlArg = process.argv[2]
const defaultIp = pickLanIPv4() || '192.168.0.20'
const url = urlArg || `http://${defaultIp}:5173`

qrcode.generate(url, { small: true })
