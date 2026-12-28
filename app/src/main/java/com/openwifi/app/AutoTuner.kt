package com.openwifi.app

import android.content.Context
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection

object AutoTuner {

    data class DnsCandidate(val name: String, val primary: String, val secondary: String)
    data class StrategyCandidate(val name: String, val args: String)

    data class TuneResult(
        val success: Boolean,
        val dnsName: String,
        val dns1: String,
        val dns2: String,
        val strategyName: String,
        val strategyArgs: String,
        val summary: String
    )

    private val dnsCandidates = listOf(
        DnsCandidate("Quad9", "9.9.9.9", "149.112.112.112"),
        DnsCandidate("AdGuard", "94.140.14.14", "94.140.15.15"),
        DnsCandidate("Яндекс", "77.88.8.8", "77.88.8.1"),
        DnsCandidate("Comss", "83.220.169.155", "212.109.195.93"),
        DnsCandidate("Cloudflare", "1.1.1.1", "1.0.0.1"),
        DnsCandidate("Google", "8.8.8.8", "8.8.4.4")
    )

    private val strategyCandidates = listOf(
        StrategyCandidate("Fake + Split + QUIC", "-o1 -o25+s -T3 -At -f-1 -r1+s -As -a1"),
        StrategyCandidate("Универсальная", "-s1 -o1 -Ar -o1 -At -f-1 -r1+s -As -a1"),
        StrategyCandidate("Disorder + Fake TTL", "-d1 -d3+s -f-1 -t3 -r1+s -a1"),
        StrategyCandidate("OOB + Disorder", "-o1 -d1 -r1+s -As -a1"),
        StrategyCandidate("Мобильная (OOB + Fake)", "-o1 -r1+s -f-1 -t3 -a1"),
        StrategyCandidate("Комбинированная (TLS)", "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -a1"),
        StrategyCandidate("Агрессивная (Disorder)", "-d1 -s1 -o1 -r1+s -f-1 -t3 -a1"),
        StrategyCandidate("Мягкая (TLS Split)", "-s1 -r1+s -a1")
    )

    private val testUrls = listOf(
        "https://www.youtube.com/generate_204",
        "https://i.ytimg.com/generate_204"
    )

    private const val TEST_PORT = 1089

    fun run(
        context: Context,
        onProgress: (String) -> Unit
    ): TuneResult {
        // Step 1: Find fastest working DNS server via direct UDP port 53 query
        onProgress("1/2 Поиск лучшего DNS-сервера...")
        var bestDns = dnsCandidates.first()
        var bestDnsMs = Long.MAX_VALUE

        for (dns in dnsCandidates) {
            onProgress("Проверка DNS: ${dns.name} (${dns.primary})...")
            val ms = testDnsServer(dns.primary)
            if (ms in 1 until bestDnsMs) {
                bestDnsMs = ms
                bestDns = dns
            }
        }

        val dnsStatus = if (bestDnsMs < Long.MAX_VALUE) {
            "Найден DNS: ${bestDns.name} (${bestDnsMs} мс)"
        } else {
            "DNS не ответили по UDP, выбран ${bestDns.name}"
        }
        onProgress(dnsStatus)

        // Step 2: Test ByeDPI strategies on temporary local SOCKS5 port
        val ciadpiBin = File(context.applicationInfo.nativeLibraryDir, "libciadpi.so")
        if (!ciadpiBin.exists()) {
            return TuneResult(
                success = false,
                dnsName = bestDns.name,
                dns1 = bestDns.primary,
                dns2 = bestDns.secondary,
                strategyName = AppPrefs.DEFAULT_PRESET_NAME,
                strategyArgs = AppPrefs.DEFAULT_ARGS,
                summary = "Ошибка: движок libciadpi.so не найден"
            )
        }

        var winningStrategy: StrategyCandidate? = null
        var bestScore = 0

        for ((index, strategy) in strategyCandidates.withIndex()) {
            onProgress("2/2 Тест стратегии ${index + 1}/${strategyCandidates.size}: ${strategy.name}...")
            val score = testStrategy(ciadpiBin, strategy.args)
            if (score > bestScore) {
                bestScore = score
                winningStrategy = strategy
            }
            // Stop early as soon as all test URLs pass
            if (score == testUrls.size) {
                break
            }
        }

        val chosen = winningStrategy ?: strategyCandidates.first()
        val success = bestScore > 0

        AppPrefs.save(
            context = context,
            dns1 = bestDns.primary,
            dns2 = bestDns.secondary,
            cmdArgs = chosen.args,
            presetName = "Авто: ${chosen.name}",
            ipv6Enabled = AppPrefs.isIpv6Enabled(context)
        )

        val summary = if (success) {
            "Готово! DNS: ${bestDns.name} (${bestDns.primary}) | Стратегия: ${chosen.name}"
        } else {
            "Рабочий обход не подтвердился. Выбран DNS ${bestDns.name} и базовая стратегия."
        }

        return TuneResult(
            success = success,
            dnsName = bestDns.name,
            dns1 = bestDns.primary,
            dns2 = bestDns.secondary,
            strategyName = "Авто: ${chosen.name}",
            strategyArgs = chosen.args,
            summary = summary
        )
    }

    private fun testDnsServer(ip: String): Long {
        return try {
            val start = System.currentTimeMillis()
            // Minimal valid DNS A-record query for "google.com"
            val query = byteArrayOf(
                0x12, 0x34, // ID
                0x01, 0x00, // Standard query, recursion desired
                0x00, 0x01, // 1 question
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x06, 'g'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'g'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
                0x03, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                0x00,
                0x00, 0x01, // Type A
                0x00, 0x01  // Class IN
            )
            DatagramSocket().use { socket ->
                socket.soTimeout = 1800
                val addr = InetAddress.getByName(ip)
                val packet = DatagramPacket(query, query.size, addr, 53)
                socket.send(packet)

                val buf = ByteArray(512)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                if (resp.length > 12) {
                    (System.currentTimeMillis() - start).coerceAtLeast(1L)
                } else {
                    -1L
                }
            }
        } catch (_: Exception) {
            -1L
        }
    }

    private fun testStrategy(ciadpiBin: File, args: String): Int {
        var process: Process? = null
        return try {
            val extraArgs = args.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val cmd = mutableListOf(
                ciadpiBin.absolutePath,
                "-i", "127.0.0.1",
                "-p", TEST_PORT.toString()
            )
            cmd.addAll(extraArgs)

            process = ProcessBuilder(cmd).redirectErrorStream(true).start()

            // Wait for SOCKS5 port to open
            var ready = false
            for (i in 1..15) {
                if (!process.isAlive) return 0
                try {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", TEST_PORT), 150)
                    }
                    ready = true
                    break
                } catch (_: Exception) {
                    Thread.sleep(100)
                }
            }
            if (!ready) return 0

            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", TEST_PORT))
            var passed = 0

            for (urlStr in testUrls) {
                if (checkUrlThroughProxy(urlStr, proxy)) {
                    passed++
                }
            }
            passed
        } catch (_: Exception) {
            0
        } finally {
            try {
                process?.destroy()
                process?.waitFor()
            } catch (_: Exception) {
            }
        }
    }

    private fun checkUrlThroughProxy(urlStr: String, proxy: Proxy): Boolean {
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection(proxy) as HttpsURLConnection).apply {
                connectTimeout = 3500
                readTimeout = 3500
                requestMethod = "HEAD"
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            code in 200..399
        } catch (_: Exception) {
            false
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
