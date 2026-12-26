package com.interdesk.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Base64
import java.util.UUID

private class MockByteStream(private val data: ByteArray) : AsyncByteReader {
    private var offset = 0

    override suspend fun readExactly(count: Int): ByteArray {
        if (count < 0 || offset + count > data.size) {
            throw InterDeskProtocolException.UnexpectedEof()
        }
        val slice = data.copyOfRange(offset, offset + count)
        offset += count
        return slice
    }
}

class InterDeskProtocolTests {

    @Test
    fun test01_dotNetGuidMixedEndianRoundTrip() {
        val expectedDotNetBytes = byteArrayOf(
            0x04, 0x03, 0x02, 0x01,
            0x06, 0x05,
            0x08, 0x07,
            0x09, 0x0A,
            0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10
        )
        val uuid = UUID.fromString("01020304-0506-0708-090A-0B0C0D0E0F10")
        assertArrayEquals(expectedDotNetBytes, uuid.toDotNetBytes())
        assertEquals(uuid, DotNetGuid.fromDotNetBytes(expectedDotNetBytes))
    }

    @Test
    fun test02_dotNet7BitEncodedStringRoundTrip() {
        val writer = BinaryDataWriter()
        val longText = "InterDesk-测试-".repeat(20)
        writer.writeDotNetString(longText)
        val reader = BinaryDataReader(writer.toByteArray())
        assertEquals(longText, reader.readDotNetString())
    }

    @Test
    fun test03_isc1HandshakeAndSessionMaterialParsing() = runTest {
        val sessionId = UUID.randomUUID()
        val udpKey = ByteArray(32) { (it + 1).toByte() }

        val serverStream = BinaryDataWriter()
        // ServerHello
        serverStream.writeUIntLE(SecureControlProtocol.CONTROL_MAGIC)
        serverStream.writeUShortLE(1u)
        serverStream.writeUByte(SecureControlHandshakeType.SERVER_HELLO.rawValue)
        serverStream.writeLen32String("win-device-0011223344")
        serverStream.writeLen32String("WORKSTATION-01")
        serverStream.writeLen32String("AB".repeat(32))
        serverStream.writeUByte(PasswordSecurityState.PASSWORD_REQUIRED.rawValue)

        // AuthenticationResult
        serverStream.writeUIntLE(SecureControlProtocol.CONTROL_MAGIC)
        serverStream.writeUShortLE(1u)
        serverStream.writeUByte(SecureControlHandshakeType.AUTHENTICATION_RESULT.rawValue)
        serverStream.writeBool(true)
        serverStream.writeUByte(SecureAuthenticationFailure.NONE.rawValue)
        serverStream.writeLen32String("OK [cap:system-audio-v1] [cap:middle-mouse-v1]")
        // SessionMaterial
        serverStream.writeGuid(sessionId)
        serverStream.writeIntLE(3)
        serverStream.writeLongLE(DotNetTime.utcTicksFromInstant(Instant.now().plusSeconds(3600)))
        serverStream.writeLen32String("reconnect-ticket-abc")
        serverStream.writeIntLE(1)
        serverStream.writeLen32String("video-ticket-1")
        serverStream.writeIntLE(1)
        serverStream.writeLen32String("file-ticket-1")
        serverStream.writeIntLE(1)
        serverStream.writeLen32String("clip-ticket-1")
        serverStream.writeUIntLE(0x1122_3344u)
        serverStream.writeIntLE(32)
        serverStream.writeBytes(udpKey)

        val mock = MockByteStream(serverStream.toByteArray())
        val hello = SecureControlProtocol.readServerHello(mock)
        assertEquals("win-device-0011223344", hello.deviceId)
        assertEquals("WORKSTATION-01", hello.deviceName)
        assertTrue(hello.requiresPasswordAuthentication)

        val auth = SecureControlProtocol.readAuthenticationResult(mock)
        assertTrue(auth.success)
        assertTrue(auth.supportsSystemAudio)
        assertTrue(auth.supportsMiddleMouseButton)
        assertFalse(auth.supportsNestedKeyboardForwarding)
        assertEquals("OK", auth.message)
        assertEquals(sessionId, auth.material?.sessionId)
        assertEquals(3, auth.material?.generation)
        assertEquals(listOf("video-ticket-1"), auth.material?.videoTickets)
        assertArrayEquals(udpKey, auth.material?.udpKey)
        assertEquals(0x1122_3344u, auth.material?.udpNoncePrefix)
    }

    @Test
    fun test04_ich1SubchannelHandshakeRoundTrip() = runTest {
        val reqBytes = SecureControlProtocol.encodeChannelHandshakeRequest(
            purpose = SecureChannelPurpose.AUDIO,
            ticket = "audio-ticket-xyz"
        )
        val (purpose, ticket) = SecureControlProtocol.readChannelHandshakeRequest(MockByteStream(reqBytes))
        assertEquals(SecureChannelPurpose.AUDIO, purpose)
        assertEquals("audio-ticket-xyz", ticket)

        val sid = UUID.randomUUID()
        val resp = SecureChannelHandshakeResponse(accepted = true, sessionId = sid, generation = 5, message = "OK")
        val respBytes = SecureControlProtocol.encodeChannelHandshakeResponse(resp)
        val decoded = SecureControlProtocol.readChannelHandshakeResponse(MockByteStream(respBytes))
        assertEquals(resp, decoded)
    }

    @Test
    fun test05_controlServerStreamParsesMixedCapabilitiesAndPayloads() = runTest {
        val writer = BinaryDataWriter()
        writer.writeUByte(99u)
        writer.writeDotNetString("Windows 11 X64 (Build 26100)")
        writer.writeUByte(105u)
        writer.writeUByte(115u)
        writer.writeUByte(185u)
        // cmd 122: Canvas
        writer.writeUByte(122u)
        writer.writeUByte(1u)
        writer.writeIntLE(2560)
        writer.writeIntLE(1440)
        writer.writeIntLE(2)
        // cmd 187: Multi-monitor topology
        writer.writeUByte(187u)
        writer.writeUByte(1u)
        writer.writeIntLE(4)
        writer.writeIntLE(0)
        writer.writeIntLE(2)
        writer.writeIntLE(0)
        writer.writeBool(true)
        writer.writeIntLE(0)
        writer.writeIntLE(0)
        writer.writeIntLE(2560)
        writer.writeIntLE(1440)
        writer.writeLen32String("主显示器")
        writer.writeIntLE(1)
        writer.writeBool(false)
        writer.writeIntLE(2560)
        writer.writeIntLE(0)
        writer.writeIntLE(1920)
        writer.writeIntLE(1080)
        writer.writeLen32String("副屏")
        writer.writeUByte(254u)

        val mock = MockByteStream(writer.toByteArray())
        assertEquals(ControlServerEvent.TargetOsInfo("Windows 11 X64 (Build 26100)"), ControlServerEventParser.readNextEvent(mock))
        assertEquals(ControlServerEvent.Capability(105u), ControlServerEventParser.readNextEvent(mock))
        assertEquals(ControlServerEvent.Capability(115u), ControlServerEventParser.readNextEvent(mock))
        assertEquals(ControlServerEvent.Capability(185u), ControlServerEventParser.readNextEvent(mock))
        assertEquals(ControlServerEvent.CanvasChanged(VideoCanvasInfo(2560, 1440, 2)), ControlServerEventParser.readNextEvent(mock))
        val topoEvent = ControlServerEventParser.readNextEvent(mock) as ControlServerEvent.DisplayTopology
        assertEquals(2, topoEvent.snapshot.monitors.size)
        assertEquals("主显示器", topoEvent.snapshot.monitors[0].label)
        assertEquals(1920, topoEvent.snapshot.monitors[1].width)
        assertEquals(ControlServerEvent.ServerDisconnected, ControlServerEventParser.readNextEvent(mock))
    }

    @Test
    fun test06_secureUdpAesGcmReplayAndXorFecRecovery() {
        val sessionId = UUID.randomUUID()
        val key = ByteArray(32) { (255 - it).toByte() }
        val crypto = SecureUdpSessionCrypto(
            sessionId = sessionId,
            generation = 2,
            baseNoncePrefix = 0xAABB_CCDDu,
            udpKey = key
        )

        val heartbeat = crypto.encryptClientHeartbeat()
        assertEquals(SecureUdpSessionCrypto.HEADER_LENGTH + SecureUdpSessionCrypto.TAG_LENGTH, heartbeat.size)

        val slice0 = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val slice1 = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val slice2 = byteArrayOf(0xAA.toByte(), 0xBB.toByte())

        val parity = ByteArray(4)
        for (s in listOf(slice0, slice1, slice2)) {
            for (i in s.indices) parity[i] = (parity[i].toInt() xor s[i].toInt()).toByte()
        }
        val fecPayload = BinaryDataWriter()
        fecPayload.writeUShortLE(0u)
        fecPayload.writeUShortLE(3u)
        fecPayload.writeUShortLE(4u)
        fecPayload.writeUShortLE(2u)
        fecPayload.writeBytes(parity)

        val p0 = crypto.encryptServerPacket(SecureUdpPacketType.VIDEO_SLICE, 10uL, 1, 3u, 0u, 1u, 0u, slice0)
        val p2 = crypto.encryptServerPacket(SecureUdpPacketType.VIDEO_SLICE, 12uL, 1, 3u, 2u, 1u, 0u, slice2)
        val pfec = crypto.encryptServerPacket(SecureUdpPacketType.FEC_SLICE, 13uL, 1, 3u, 0u, 1u, 0u, fecPayload.toByteArray())

        val assembler = UdpVideoFrameAssembler()
        val d0 = requireNotNull(crypto.decryptServerPacket(p0))
        assertNull(crypto.decryptServerPacket(p0)) // replay rejected
        assertNull(assembler.ingest(d0.metadata, d0.plaintext))

        val d2 = requireNotNull(crypto.decryptServerPacket(p2))
        assertNull(assembler.ingest(d2.metadata, d2.plaintext))

        val dfec = requireNotNull(crypto.decryptServerPacket(pfec))
        val frame = requireNotNull(assembler.ingest(dfec.metadata, dfec.plaintext))
        assertEquals(1, frame.frameId)
        assertEquals(1u.toUByte(), frame.codecFlag)
        assertArrayEquals(slice0 + slice1 + slice2, frame.data)
    }

    @Test
    fun test07_annexBParserExtractsH264AndH265ParameterSets() {
        val h264 = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xE0.toByte(), 0x1E,
            0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21
        )
        val parsed = AnnexBParser.parseAccessUnit(h264, isHevc = false)
        assertTrue(parsed.isKeyFrame)
        assertEquals(1, parsed.sps.size)
        assertArrayEquals(byteArrayOf(0x67, 0x42, 0xE0.toByte(), 0x1E), parsed.sps[0])
        assertArrayEquals(byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()), parsed.pps[0])
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x04, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21),
            parsed.lengthPrefixedSampleData
        )

        val hevc = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0xAA.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x42, 0x01, 0xBB.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x44, 0x01, 0xCC.toByte(),
            0x00, 0x00, 0x01, 0x26, 0x01, 0xDD.toByte(), 0xEE.toByte()
        )
        val parsedHevc = AnnexBParser.parseAccessUnit(hevc, isHevc = true)
        assertTrue(parsedHevc.isKeyFrame)
        assertEquals(1, parsedHevc.vps.size)
        assertEquals(1, parsedHevc.sps.size)
        assertEquals(1, parsedHevc.pps.size)
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x04, 0x26, 0x01, 0xDD.toByte(), 0xEE.toByte()),
            parsedHevc.lengthPrefixedSampleData
        )
    }

    @Test
    fun test08_tcpVideoV1FrameRoundTrip() = runTest {
        val frame = TcpVideoV1Frame(
            codecFlag = VideoCodecFlag.H265_HARDWARE,
            cursorId = 7u,
            payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x26, 0x01)
        )
        val encoded = frame.encode()
        val decoded = TcpVideoV1Frame.read(MockByteStream(encoded))
        assertEquals(frame, decoded)
    }

    @Test
    fun test09_lanDiscoveryProtocolParserAndSerializer() {
        val raw = "INTRA_DESK:My%20PC|Windows%2011|3|abc1234567890def|eth0|Ethernet|deadbeef"
        val ad = requireNotNull(LanDiscoveryProtocol.parse(raw))
        assertEquals("My PC", ad.deviceName)
        assertEquals("Windows 11", ad.osVersionTag)
        assertEquals("abc1234567890def", ad.deviceId)
        assertEquals(NetworkAdapterKind.ETHERNET, ad.adapterKind)
        assertEquals("deadbeef", ad.discoveryKey)
        assertEquals(ad, LanDiscoveryProtocol.parse(LanDiscoveryProtocol.serialize(ad)))
    }

    @Test
    fun test10_deviceIdExtensionAsn1DerExtraction() {
        fun der(tag: Int, content: ByteArray): ByteArray =
            DeviceIdentityCertificateGenerator.derTlv(tag, content)

        val deviceId = "interdesk-win-001122"
        val utf8Inner = der(0x0C, deviceId.toByteArray(StandardCharsets.UTF_8))
        val oidNode = der(0x06, DeviceCertificateInspector.DEVICE_ID_EXTENSION_OID_DER_BYTES)
        val extValue = der(0x04, utf8Inner)
        val extSeq = der(0x30, oidNode + extValue)
        val extensions = der(0x30, extSeq)
        val explicit3 = der(0xA3, extensions)
        val tbs = der(0x30, der(0x02, byteArrayOf(0x01)) + explicit3)
        val cert = der(0x30, tbs)

        val identity = DeviceCertificateInspector.inspect(cert, requireEcdsaKey = false)
        assertEquals(deviceId, identity.deviceId)
        assertEquals(64, identity.fingerprint.length)
    }

    @Test
    fun test11_clipboardProtocolTextSnapshotRoundTrip() = runTest {
        val payload = ClipboardProtocol.encodeTextSnapshot(
            text = "Hello InterDesk 中文剪贴板!",
            originSessionId = "android-session-01",
            version = 12345L
        )
        val frame = ClipboardFrame(messageType = ClipboardMessageType.CLIPBOARD_OFFER, payload = payload)
        val encoded = ClipboardProtocol.encodeFrame(frame)
        val decodedFrame = ClipboardProtocol.readFrame(MockByteStream(encoded))
        assertEquals(ClipboardMessageType.CLIPBOARD_OFFER, decodedFrame.messageType)
        val snapshot = ClipboardProtocol.decodeTextSnapshot(decodedFrame.payload)
        assertEquals("android-session-01", snapshot.originSessionId)
        assertEquals(12345L, snapshot.version)
        assertEquals("Hello InterDesk 中文剪贴板!", snapshot.text)
    }

    @Test
    fun test12_systemAudioProtocolRoundTrip() = runTest {
        val packet = SystemAudioPacket(
            sequence = 42u,
            samplePosition = 960L * 42L,
            payload = byteArrayOf(0xFC.toByte(), 0x01, 0x02, 0x03, 0x04)
        )
        val wire = SystemAudioProtocol.FORMAT_HEADER + SystemAudioProtocol.encodeFrame(packet)
        val mock = MockByteStream(wire)
        SystemAudioProtocol.readFormat(mock)
        val decoded = SystemAudioProtocol.readFrame(mock)
        assertEquals(packet, decoded)
    }

    @Test
    fun test13_udpReplayWindow512AndZeroFalseLossAcrossBoundary() {
        val window = SecureReplayWindow()
        assertTrue(window.tryAccept(600uL))
        assertTrue(window.tryAccept(200uL))
        assertFalse(window.tryAccept(200uL))
        assertTrue(window.tryAccept(89uL))
        assertFalse(window.tryAccept(88uL))

        val assembler = UdpVideoFrameAssembler()
        val sid = UUID.randomUUID()
        for (idx in 0 until 39) {
            val meta = SecureUdpPacketMetadata(
                SecureUdpPacketType.VIDEO_SLICE, sid, 1, (idx + 1).toULong(),
                1, 40u, idx.toUShort(), 1u, 0u, 4
            )
            assertNull(assembler.ingest(meta, byteArrayOf(1, 2, 3, 4)))
        }
        assertEquals(0.0, assembler.drainPacketLossPercent(), 0.001)
        val lastMeta = SecureUdpPacketMetadata(
            SecureUdpPacketType.VIDEO_SLICE, sid, 1, 40uL,
            1, 40u, 39u, 1u, 0u, 4
        )
        assertNotNull(assembler.ingest(lastMeta, byteArrayOf(1, 2, 3, 4)))
        assertEquals(0.0, assembler.drainPacketLossPercent(), 0.001)
    }

    @Test
    fun test14_wanVideoTuningAndFeedbackEncoding() = runTest {
        val tuning = ControlCommandEncoder.setVideoTuning(lockTargetFps = true, highRefresh = true)
        assertEquals(15, tuning.size)
        assertEquals(176.toByte(), tuning[0])
        assertEquals(2.toByte(), tuning[1])
        assertEquals(96.toByte(), tuning[2])
        assertEquals(200.toByte(), tuning[5])
        assertEquals(1.toByte(), tuning[14])

        val feedback = ControlCommandEncoder.videoAdaptiveFeedback(
            peerRttMs = 22,
            receiveBitrateBps = 14_500_000L,
            presentedFps = 120,
            packetLossPercent = 0.5
        )
        assertEquals(46, feedback.size)
        assertEquals(119.toByte(), feedback[0])

        val extFeedback = ControlCommandEncoder.videoAdaptiveFeedback(
            peerRttMs = 18,
            receiveBitrateBps = 24_000_000L,
            presentedFps = 120,
            packetLossPercent = 0.0,
            receiverEpoch = 1L,
            sampleSequence = 7L
        )
        assertEquals(62, extFeedback.size)
        assertEquals(166.toByte(), extFeedback[0])

        val enableRepair = ControlCommandEncoder.enableUdpVideoRepair()
        val nack = requireNotNull(ControlCommandEncoder.udpVideoNack(42, listOf(3u, 7u)))
        assertEquals(11, nack.size)
        val probeReq = ControlCommandEncoder.bandwidthProbeRequest(1u, 99)
        assertEquals(7, probeReq.size)
        val probeRes = ControlCommandEncoder.bandwidthProbeResult(99, 45_000_000L, 120, 16, 1u)
        assertEquals(23, probeRes.size)

        val combined = tuning + feedback + extFeedback + enableRepair + nack + probeReq + probeRes +
            ControlCommandEncoder.setTargetFps(120)
        val mock = MockByteStream(combined)
        for (expected in listOf<UByte>(176u, 119u, 166u, 161u, 163u, 170u, 172u)) {
            assertEquals(ControlClientCommand.Ignored(expected), ControlClientCommandParser.readNextCommand(mock))
        }
        assertEquals(ControlClientCommand.SetTargetFps(120), ControlClientCommandParser.readNextCommand(mock))

        val assembler = UdpVideoFrameAssembler()
        val sid = UUID.randomUUID()
        assembler.ingest(
            SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 1uL, 10, 3u, 0u, 3u, 0u, 2),
            byteArrayOf(1, 2)
        )
        assembler.ingest(
            SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 2uL, 10, 3u, 2u, 3u, 0u, 2),
            byteArrayOf(5, 6)
        )
        assembler.ingest(
            SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 3uL, 11, 2u, 0u, 3u, 0u, 2),
            byteArrayOf(7, 8)
        )
        val nacks = assembler.collectMissingSlicesForNack()
        assertEquals(1, nacks.size)
        assertEquals(10, nacks[0].frameId)
        assertEquals(listOf<UShort>(1u), nacks[0].slices)
        assertTrue(assembler.collectMissingSlicesForNack().isEmpty())
    }

    @Test
    fun test15_hidUsageAndMacKeyMapping() {
        assertEquals(0x41u.toUByte(), WindowsVirtualKey.vkCodeForHidUsage(0x04))
        assertEquals(WindowsVirtualKey.ENTER, WindowsVirtualKey.vkCodeForHidUsage(0x28))
        assertEquals(WindowsVirtualKey.F1, WindowsVirtualKey.vkCodeForHidUsage(0x3A))
        assertEquals(WindowsVirtualKey.F12, WindowsVirtualKey.vkCodeForHidUsage(0x45))
        assertEquals(WindowsVirtualKey.CONTROL, WindowsVirtualKey.vkCodeForHidUsage(0xE0))
        assertEquals(WindowsVirtualKey.KeyStroke(0x41u, true), WindowsVirtualKey.keyStrokeFor('A'))
        assertEquals(WindowsVirtualKey.CONTROL, MacKeyMapping.windowsVkForMacKeyCode(0x37u, mapCommandToControl = true))
        assertEquals(0x37u.toUShort(), MacKeyMapping.macKeyCodeForWindowsVk(WindowsVirtualKey.CONTROL, mapControlToCommand = true))
    }

    @Test
    fun test16_selfSignedDeviceCertificateAndInternetRegistryProtocol() = runTest {
        val deviceId = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val generated = DeviceIdentityCertificateGenerator.generate(deviceId)
        val inspected = DeviceCertificateInspector.inspect(generated.certificateDer, requireEcdsaKey = true)
        assertEquals(deviceId, inspected.deviceId)
        assertEquals(generated.fingerprint, inspected.fingerprint)
        assertEquals(64, inspected.fingerprint.length)

        val nonce = ByteArray(32) { 0x42 }
        val transcript = InternetRegistryProtocol.createAuthTranscript(nonce, deviceId, generated.fingerprint)
        val sig = InternetRegistryProtocol.signAuthTranscript(generated.privateKeyRaw, transcript)
        assertEquals(64, sig.size)

        // Verify signature against certificate's public key
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(generated.certificateDer)) as X509Certificate
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(cert.publicKey)
        verifier.update(transcript)
        assertTrue(verifier.verify(DeviceIdentityCertificateGenerator.p1363SignatureToDer(sig)))

        val dirPayload = BinaryDataWriter()
        dirPayload.writeIntLE(1)
        dirPayload.writeLen32String("842915306")
        dirPayload.writeLen32String("SERVER-2025")
        dirPayload.writeLen32String(InternetRegistryProtocol.createDiscoveryKey(deviceId))
        dirPayload.writeLongLE(639_000_000_000_000_000L)
        dirPayload.writeLen32String("Windows Server 2025")

        val reqId = UUID.randomUUID()
        val encoded = InternetRegistryProtocol.encodeFrame(
            InternetFrame(InternetMessageType.DEVICE_DIRECTORY_RESULT, reqId, dirPayload.toByteArray())
        )
        val decoded = InternetRegistryProtocol.readFrame(MockByteStream(encoded))
        assertEquals(InternetMessageType.DEVICE_DIRECTORY_RESULT, decoded.messageType)
        assertEquals(reqId, decoded.requestId)

        val entries = InternetRegistryProtocol.decodeDeviceDirectoryResult(decoded.payload, includesMetadata = true)
        assertEquals(1, entries.size)
        assertEquals("842915306", entries[0].publicId)
        assertEquals("SERVER-2025", entries[0].deviceName)
        assertEquals("Windows Server 2025", entries[0].osVersionTag)
    }

    @Test
    fun test17_relayLeaseAndIrl1AttachRoundTrip() = runTest {
        val reqPayload = InternetRegistryProtocol.encodeRelayRequest(
            targetDeviceId = "177 526 1957",
            purpose = RelayPurpose.CONTROL
        )
        val reqReader = BinaryDataReader(reqPayload)
        assertEquals("1775261957", reqReader.readLen32String(maxBytes = 128))
        assertEquals(RelayPurpose.CONTROL.rawValue, reqReader.readUByte())
        assertEquals(0, reqReader.remainingCount)

        val leaseGuid = UUID.randomUUID()
        val token = ByteArray(32) { (it + 10).toByte() }
        val leaseWriter = BinaryDataWriter()
        leaseWriter.writeBool(true)
        leaseWriter.writeLen32String("ccvcv.top")
        leaseWriter.writeIntLE(39711)
        leaseWriter.writeBytes(leaseGuid.toDotNetBytes())
        leaseWriter.writeIntLE(32)
        leaseWriter.writeBytes(token)
        leaseWriter.writeLongLE(639_000_000_000_000_000L)
        leaseWriter.writeLen32String("INTRADESK_RELAY_ENDPOINTS_V1|1.2.3.4|5.6.7.8")
        leaseWriter.writeLen32String("win-target-device-00112233445566")
        leaseWriter.writeUByte(RelayAddressFamily.IPV4.rawValue)

        val decodedLease = InternetRegistryProtocol.decodeRelayLeaseResult(leaseWriter.toByteArray())
        assertTrue(decodedLease.success)
        assertEquals("ccvcv.top", decodedLease.relayHost)
        assertEquals(39711, decodedLease.relayPort)
        assertArrayEquals(leaseGuid.toDotNetBytes(), decodedLease.leaseIdRaw)
        assertArrayEquals(token, decodedLease.controllerToken)
        assertEquals("win-target-device-00112233445566", decodedLease.targetDeviceId)
        assertEquals(RelayAddressFamily.IPV4, decodedLease.addressFamily)

        val attachBytes = InternetRegistryProtocol.encodeRelayAttach(
            leaseIdRaw = decodedLease.leaseIdRaw,
            role = RelayRole.CONTROLLER,
            purpose = RelayPurpose.CONTROL,
            token = decodedLease.controllerToken
        )
        assertEquals(56, attachBytes.size)
        val attachReader = BinaryDataReader(attachBytes)
        assertEquals(InternetRegistryProtocol.RELAY_MAGIC, attachReader.readUIntLE())
        assertEquals(1u.toUShort(), attachReader.readUShortLE())
        assertArrayEquals(leaseGuid.toDotNetBytes(), attachReader.readBytes(16))
        assertEquals(RelayRole.CONTROLLER.rawValue, attachReader.readUByte())
        assertEquals(RelayPurpose.CONTROL.rawValue, attachReader.readUByte())
        assertArrayEquals(token, attachReader.readBytes(32))

        val resultWriter = BinaryDataWriter()
        resultWriter.writeUIntLE(InternetRegistryProtocol.RELAY_MAGIC)
        resultWriter.writeUShortLE(1u)
        resultWriter.writeBool(true)
        resultWriter.writeLen32String("INTRADESK_RELAY_ENDPOINTS_V1|1.2.3.4|5.6.7.8")
        val attachResp = InternetRegistryProtocol.readRelayAttachResult(MockByteStream(resultWriter.toByteArray()))
        assertTrue(attachResp.accepted)
        assertEquals("INTRADESK_RELAY_ENDPOINTS_V1|1.2.3.4|5.6.7.8", attachResp.message)
    }

    @Test
    fun test18_deviceWallpaperProtocolRoundTrip() {
        val reqPayload = InternetRegistryProtocol.encodeDeviceWallpaperRequest("177 526 1957", "A1B2C3D4")
        val reqReader = BinaryDataReader(reqPayload)
        assertEquals("1775261957", reqReader.readLen32String(maxBytes = 128))
        assertEquals("A1B2C3D4", reqReader.readLen32String(maxBytes = 64))

        val respWriter = BinaryDataWriter()
        respWriter.writeLen32String("1775261957")
        respWriter.writeBool(true)
        respWriter.writeBool(false)
        respWriter.writeLen32String("DEADBEEF12345678")
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        respWriter.writeIntLE(fakeJpeg.size)
        respWriter.writeBytes(fakeJpeg)

        val decoded = InternetRegistryProtocol.decodeDeviceWallpaperResult(respWriter.toByteArray())
        assertEquals("1775261957", decoded.publicId)
        assertTrue(decoded.hasWallpaper)
        assertFalse(decoded.notModified)
        assertEquals("DEADBEEF12345678", decoded.wallpaperHash)
        assertArrayEquals(fakeJpeg, decoded.imageData)
    }

    @Test
    fun test19_p2pDatagramCryptoAndCandidateDecode() {
        val leaseId = UUID.randomUUID().toDotNetBytes()
        val token = ByteArray(32) { it.toByte() }
        val secret = ByteArray(32) { (255 - it).toByte() }

        val attachKey = P2pDatagramProtocol.deriveAttachKey(token, leaseId, RelayRole.CONTROLLER)
        val peerKey = P2pDatagramProtocol.derivePeerPathKey(secret, leaseId)
        assertEquals(32, attachKey.size)
        assertEquals(32, peerKey.size)

        val payload = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte())
        val packet = P2pDatagramProtocol.createAuthenticatedPacket(
            key = peerKey,
            packetType = P2pPacketType.VIDEO_DATA,
            leaseIdRaw = leaseId,
            role = RelayRole.CONTROLLER,
            sequence = 42uL,
            payload = payload
        )
        assertEquals(P2pDatagramProtocol.HEADER_LENGTH + 4 + P2pDatagramProtocol.AUTH_TAG_LENGTH, packet.size)

        val parsed = requireNotNull(P2pDatagramProtocol.authenticatePacket(packet, peerKey))
        assertEquals(P2pPacketType.VIDEO_DATA, parsed.packetType)
        assertArrayEquals(leaseId, parsed.leaseIdRaw)
        assertEquals(RelayRole.CONTROLLER, parsed.role)
        assertEquals(42uL, parsed.sequence)
        assertArrayEquals(payload, parsed.payload)

        val tampered = packet.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        assertNull(P2pDatagramProtocol.authenticatePacket(tampered, peerKey))

        val cand = BinaryDataWriter()
        cand.writeUByte(4u)
        cand.writeUShortLE(51234u)
        cand.writeBytes(byteArrayOf(1, 2, 3, 4))
        cand.writeBool(true)
        cand.writeUByte(4u)
        cand.writeUShortLE(54321u)
        cand.writeBytes(byteArrayOf(5, 6, 7, 8))
        val decodedCand = P2pDatagramProtocol.decodeCandidatePayload(cand.toByteArray())
        assertEquals(51234u.toUShort(), decodedCand.observedEndpoint.port)
        assertEquals(54321u.toUShort(), decodedCand.peerEndpoint?.port)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), decodedCand.peerEndpoint?.addressBytes)
    }

    @Test
    fun test20_fileTransferV2ProtocolRoundTrip() = runTest {
        val preface = FileTransferV2Protocol.prefaceData
        assertEquals(7, preface.size)
        FileTransferV2Protocol.readAndValidatePreface(MockByteStream(preface))

        val tid = UUID.randomUUID()
        val openPayload = FileTransferV2Protocol.encodeOpenPayload("""C:\Users\Admin\Desktop\demo.pdf""", 4096L)
        val openWire = FileTransferV2Protocol.encodeFrame(
            FileTransferFrame(FileTransferFrameType.UPLOAD_OPEN, 0u, tid, openPayload)
        )
        val decodedOpenFrame = FileTransferV2Protocol.readFrame(MockByteStream(openWire))
        assertEquals(FileTransferFrameType.UPLOAD_OPEN, decodedOpenFrame.type)
        assertEquals(tid, decodedOpenFrame.transferId)
        val decodedOpen = FileTransferV2Protocol.decodeOpenPayload(decodedOpenFrame.payload)
        assertEquals("""C:\Users\Admin\Desktop\demo.pdf""", decodedOpen.path)
        assertEquals(4096L, decodedOpen.length)

        val resPayload = FileTransferV2Protocol.encodeResultPayload(FileTransferResultPayload(true, 4096L, ""))
        val decodedRes = FileTransferV2Protocol.decodeResultPayload(resPayload)
        assertTrue(decodedRes.success)
        assertEquals(4096L, decodedRes.length)
        assertEquals("", decodedRes.error)

        val chunk = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), 0x42)
        val dataPayload = FileTransferV2Protocol.encodeDataPayload(1024L, chunk)
        val decodedData = FileTransferV2Protocol.decodeDataPayload(dataPayload)
        assertEquals(1024L, decodedData.offset)
        assertArrayEquals(chunk, decodedData.chunk)

        val caps = FileTransferV2Protocol.decodeCapabilities(
            byteArrayOf((FileTransferCapabilities.RAW_STREAM.rawValue or FileTransferCapabilities.REUSE_CONNECTION.rawValue).toByte())
        )
        assertTrue(caps.contains(FileTransferCapabilities.RAW_STREAM))
        assertTrue(caps.contains(FileTransferCapabilities.REUSE_CONNECTION))
    }

    @Test
    fun test21_remoteCursorAndNativeCursorDecoding() {
        val w110 = BinaryDataWriter()
        w110.writeUByte(1u)
        w110.writeUByte(RemoteCursorMessageKind.STATE.rawValue)
        w110.writeUByte(0x01u)
        w110.writeUByte(RemoteStandardCursorType.I_BEAM.rawValue)
        w110.writeULongLE(0x1234_5678uL)
        w110.writeIntLE(32)
        w110.writeIntLE(32)
        w110.writeIntLE(16)
        w110.writeIntLE(16)
        w110.writeIntLE(500)
        w110.writeIntLE(300)
        w110.writeIntLE(0)
        w110.writeIntLE(0)

        val p110 = RemoteCursorPacket.decode(w110.toByteArray())
        assertEquals(RemoteCursorMessageKind.STATE, p110.kind)
        assertTrue(p110.isVisible)
        assertFalse(p110.isEmbeddedInVideo)
        assertEquals(RemoteStandardCursorType.I_BEAM, p110.standardType)
        assertEquals(500, p110.screenX)
        assertEquals(300, p110.screenY)

        val w112 = BinaryDataWriter()
        w112.writeUByte(3u)
        w112.writeUByte(RemoteStandardCursorType.HAND.rawValue)
        w112.writeBool(true)
        w112.writeULongLE(0xAABBCCDDuL)
        w112.writeLongLE(42L)
        w112.writeIntLE(5)
        w112.writeIntLE(0)
        w112.writeIntLE(32)
        w112.writeIntLE(32)

        val p112 = RemoteNativeCursorPacket.decode(w112.toByteArray())
        assertEquals(RemoteStandardCursorType.HAND, p112.standardType)
        assertTrue(p112.isVisible)
        assertEquals(5, p112.hotspotX)
        assertEquals(32, p112.hostCursorWidth)
        assertNull(p112.mask)
        assertNull(p112.color)
    }

    @Test
    fun test22_cloudAccountProtocolHelpersAndBindSigning() {
        assertEquals(
            "https://custom.local:39723",
            CloudAccountProtocol.deriveDefaultApiBaseUrl("https://custom.local:39723/", "ccvcv.top")
        )
        assertEquals(
            "https://relay.example.com:39723",
            CloudAccountProtocol.deriveDefaultApiBaseUrl(null, "relay.example.com")
        )
        assertEquals(
            "https://ccvcv.top:39723",
            CloudAccountProtocol.deriveDefaultApiBaseUrl("", "")
        )
        assertEquals(
            "http://192.168.10.5:39713",
            CloudAccountProtocol.normalizeApiBaseUrl("http://192.168.10.5:39713/")
        )

        assertTrue(CloudAccountProtocol.isValidUsername("user_01.test-a"))
        assertFalse(CloudAccountProtocol.isValidUsername("ab"))
        assertFalse(CloudAccountProtocol.isValidUsername("bad user!"))
        assertTrue(CloudAccountProtocol.isValidPassword("StrongPass123"))
        assertFalse(CloudAccountProtocol.isValidPassword("1234567"))

        assertNotNull(CloudAccountProtocol.parseIso8601Instant("2026-12-01T10:30:00Z"))
        assertNotNull(CloudAccountProtocol.parseIso8601Instant("2026-12-01T10:30:00.1234567Z"))

        val identity = DeviceIdentityCertificateGenerator.generate("android-cloud-bind-test-00112233")
        val nonce = ByteArray(32) { ((it * 7 + 3) and 0xFF).toByte() }
        val sigB64 = CloudAccountProtocol.signBindChallenge(
            identity = identity,
            nonceBase64 = Base64.getEncoder().encodeToString(nonce)
        )
        val sigRaw = Base64.getDecoder().decode(sigB64)
        assertEquals(64, sigRaw.size)

        val expectedTranscript = InternetRegistryProtocol.createAuthTranscript(nonce, identity.deviceId, identity.fingerprint)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(identity.certificateDer)) as X509Certificate
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(cert.publicKey)
        verifier.update(expectedTranscript)
        assertTrue(verifier.verify(DeviceIdentityCertificateGenerator.p1363SignatureToDer(sigRaw)))

        val deviceJson = """
        [
          {
            "deviceId": "dev-win-001",
            "publicId": "1234567890",
            "deviceName": "Office-PC",
            "alias": "公司主力机",
            "fingerprint": "AABBCCDD",
            "enabled": true,
            "online": true,
            "createdUtc": "2026-12-01T10:00:00Z",
            "lastSeenUtc": "2026-12-01T10:15:00Z",
            "boundUtc": "2026-12-01T10:01:00Z"
          }
        ]
        """.trimIndent()
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<List<CloudBoundDevice>>(deviceJson)
        assertEquals(1, decoded.size)
        assertEquals("公司主力机", decoded[0].effectiveDisplayName)
        assertEquals("1234567890", decoded[0].publicId)
        assertTrue(decoded[0].online)
    }

    @Test
    fun test23_relayEndpointMetadataParsingAndUdpLossStats() {
        val parsed = InternetRegistryProtocol.parseRelayEndpointMetadata(
            "INTRADESK_RELAY_ENDPOINTS_V1|::ffff:1.2.3.4|113.78.255.121"
        )
        assertEquals(RelayEndpointMetadata("1.2.3.4", "113.78.255.121"), parsed)
        assertNull(InternetRegistryProtocol.parseRelayEndpointMetadata(null))
        assertNull(InternetRegistryProtocol.parseRelayEndpointMetadata(""))
        assertNull(InternetRegistryProtocol.parseRelayEndpointMetadata("INTRADESK_RELAY_ENDPOINTS_V1|0.0.0.0|1.2.3.4"))
        assertNull(InternetRegistryProtocol.parseRelayEndpointMetadata("INTRADESK_RELAY_ENDPOINTS_V1|1.2.3.4|::"))
        assertNull(InternetRegistryProtocol.parseRelayEndpointMetadata("INVALID|1.2.3.4|5.6.7.8"))

        val resolved = InternetRegistryProtocol.resolvePreferredRelayEndpointMetadata(
            fallbackLeaseMessage = "INTRADESK_RELAY_ENDPOINTS_V1|10.0.0.1|10.0.0.2",
            preferredAttachMessage = "INTRADESK_RELAY_ENDPOINTS_V1|2.2.2.2|3.3.3.3"
        )
        assertEquals("2.2.2.2", resolved?.observedLocalAddress)
        assertEquals("3.3.3.3", resolved?.observedPeerAddress)

        val assembler = UdpVideoFrameAssembler()
        val sid = UUID.randomUUID()
        val f1Meta = SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 1uL, 1, 2u, 0u, 1u, 0u, 4)
        val f1Meta2 = SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 2uL, 1, 2u, 1u, 1u, 0u, 4)
        assertNull(assembler.ingest(f1Meta, byteArrayOf(1, 2, 3, 4)))
        assertNotNull(assembler.ingest(f1Meta2, byteArrayOf(5, 6, 7, 8)))
        assertEquals(0.0, assembler.drainPacketLossPercent(), 0.001)

        val f3Meta = SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 3uL, 3, 2u, 0u, 1u, 0u, 4)
        val f3Meta2 = SecureUdpPacketMetadata(SecureUdpPacketType.VIDEO_SLICE, sid, 1, 4uL, 3, 2u, 1u, 1u, 0u, 4)
        assembler.ingest(f3Meta, byteArrayOf(1, 2, 3, 4))
        assembler.ingest(f3Meta2, byteArrayOf(5, 6, 7, 8))
        assertEquals(50.0, assembler.drainPacketLossPercent(), 0.5)
    }

    @Test
    fun test24_rustQuicVoicePortForwardUnicodePrivacyDpiAndGamepadCodecs() = runTest {
        // 1. Rust QUIC marker, HMAC auth, ACK, and IDUQ tunnel
        val fp = "a1".repeat(32)
        val marker = RustQuicChannelProtocol.buildCapabilityMarker(50003, fp)
        assertEquals("[cap:rust-quic-v1:50003:$fp]", marker)

        val parsed = RustQuicChannelProtocol.parseAndStripCapabilityMarker("OK [cap:system-audio-v1] $marker")
        assertEquals(50003, parsed.port)
        assertEquals(fp, parsed.fingerprint)
        assertEquals("OK [cap:system-audio-v1]", parsed.cleanedMessage)

        val sid = UUID.randomUUID()
        val key = ByteArray(32) { (it xor 0x5A).toByte() }
        val authPkt = RustQuicChannelProtocol.buildAuthPacket(sid, 7, key)
        assertEquals(RustQuicChannelProtocol.AUTH_PACKET_LENGTH, authPkt.size)
        val verified = RustQuicChannelProtocol.verifyAuthPacket(authPkt) { qSid, qGen ->
            if (qSid == sid && qGen == 7) key else null
        }
        assertEquals(sid, verified?.sessionId)
        assertEquals(7, verified?.generation)
        assertTrue(RustQuicChannelProtocol.isAuthAckPacket(RustQuicChannelProtocol.buildAuthAckPacket()))

        val inner = byteArrayOf(0xC0.toByte(), 0x00, 0x00, 0x01, 0x99.toByte())
        val wrapped = RustQuicChannelProtocol.wrapTunnelPacket(inner)
        assertTrue(RustQuicChannelProtocol.isTunnelPacket(wrapped))
        assertArrayEquals(inner, RustQuicChannelProtocol.unwrapTunnelPacket(wrapped))

        // 2. Voice Uplink & Port Forward & Remote Terminal
        val hello = VoiceUplinkHello(VoiceUplinkTargetMode.AUTO_PREFER_VIRTUAL_MIC, 120)
        val helloWire = VoiceUplinkProtocol.encodeUplinkHello(hello)
        assertEquals(VoiceUplinkProtocol.UPLINK_HELLO_LENGTH, helloWire.size)
        assertArrayEquals(VoiceUplinkProtocol.UPLINK_MAGIC, helloWire.copyOfRange(0, 4))
        assertEquals(hello, VoiceUplinkProtocol.decodeUplinkHelloTail(helloWire.copyOfRange(4, helloWire.size)))

        val ack = VoiceUplinkAck(VoiceUplinkAckStatus.ACCEPTED, VoiceUplinkTargetMode.SPEAKER_TALK, "Speakers", "OK")
        assertEquals(ack, VoiceUplinkProtocol.readAck(MockByteStream(VoiceUplinkProtocol.encodeAck(ack))))

        val openPayload = PortForwardProtocol.encodeOpen("127.0.0.1", 8080)
        val openFrame = PortForwardFrame(42u, PortForwardOp.OPEN, openPayload)
        val decodedFrame = PortForwardProtocol.readFrame(MockByteStream(PortForwardProtocol.encodeFrame(openFrame)))
        assertEquals(openFrame, decodedFrame)
        val decodedTarget = PortForwardProtocol.decodeOpen(decodedFrame.payload)
        assertEquals("127.0.0.1", decodedTarget.remoteHost)
        assertEquals(8080, decodedTarget.remotePort)

        val termReq = TerminalOpenRequest(columns = 120, rows = 40)
        val termDecoded = RemoteTerminalProtocol.decodeOpen(RemoteTerminalProtocol.encodeOpen(termReq))
        assertEquals(termReq, termDecoded)

        // 3. Server events 188, 190, 193, 199, 192, 195, 213, 212
        val sWriter = BinaryDataWriter()
        sWriter.writeUByte(188u)
        sWriter.writeUByte(190u)
        sWriter.writeUByte(193u)
        sWriter.writeUByte(199u)
        sWriter.writeUByte(192u)
        sWriter.writeIntLE(144)
        sWriter.writeUByte(195u)
        sWriter.writeBool(true)
        sWriter.writeIntLE(150)
        sWriter.writeIntLE(125)
        sWriter.writeIntLE(2)
        sWriter.writeIntLE(100)
        sWriter.writeIntLE(150)
        sWriter.writeUByte(213u)
        sWriter.writeUByte((GamepadCapabilityFlags.VIGEM_READY.toInt() or GamepadCapabilityFlags.RUMBLE_SUPPORTED.toInt()).toUByte())
        sWriter.writeUByte(212u)
        sWriter.writeUByte(0u)
        sWriter.writeUByte(200u)
        sWriter.writeUByte(80u)
        sWriter.writeUByte(1u)

        val sMock = MockByteStream(sWriter.toByteArray())
        assertEquals(ControlServerEvent.Capability(188u), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(ControlServerEvent.Capability(190u), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(ControlServerEvent.Capability(193u), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(ControlServerEvent.Capability(199u), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(ControlServerEvent.RefreshRateHz(144), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(
            ControlServerEvent.DpiScaleState(RemoteDisplayDpiScaleState(true, 150, 125, listOf(100, 150))),
            ControlServerEventParser.readNextEvent(sMock)
        )
        assertEquals(ControlServerEvent.GamepadCapability(0x03u), ControlServerEventParser.readNextEvent(sMock))
        assertEquals(ControlServerEvent.GamepadRumble(0u, 200u, 80u, 1u), ControlServerEventParser.readNextEvent(sMock))

        // 4. Client commands round-trip
        val cData = requireNotNull(ControlCommandEncoder.unicodeText("你好 InterDesk 🚀")) +
            ControlCommandEncoder.setPrivacyScreenEnabled(true) +
            ControlCommandEncoder.mouseXButton1Down(0.25f, 0.75f) +
            ControlCommandEncoder.mouseHorizontalWheel(-120) +
            ControlCommandEncoder.setDpiScale(125) +
            ControlCommandEncoder.gamepadPlug(0u, true) +
            ControlCommandEncoder.gamepadState(
                GamepadStatePacket(0u, 0x1000u, 128u, 255u, 1000, -1000, 500, -500)
            ) +
            ControlCommandEncoder.gracefulDisconnect()

        val cMock = MockByteStream(cData)
        assertEquals(ControlClientCommand.UnicodeText("你好 InterDesk 🚀"), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.SetPrivacyScreenEnabled(true), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.MouseXButton1Down(0.25f, 0.75f), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.MouseHorizontalWheel(-120), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.Ignored(196u), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.Ignored(211u), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.Ignored(210u), ControlClientCommandParser.readNextCommand(cMock))
        assertEquals(ControlClientCommand.GracefulDisconnect, ControlClientCommandParser.readNextCommand(cMock))

        // 5. SecureUdp Rust Media packet round-trip + CloudAccount bare-host normalization
        val udpKey = ByteArray(32) { (it + 1).toByte() }
        val crypto = SecureUdpSessionCrypto(UUID.randomUUID(), 1, 0x1234_5678u, udpKey)
        val hb = crypto.encryptClientHeartbeat(advertiseRustMedia = true)
        val decHb = requireNotNull(crypto.decryptClientPacket(hb))
        assertEquals(SecureUdpSessionCrypto.RUST_MEDIA_CAPABILITY_FLAG, decHb.metadata.sliceIndex)

        val rmCtrl = crypto.encryptClientRustMediaControl(byteArrayOf(0x10, 0x03, 0x01))
        val decCtrl = requireNotNull(crypto.decryptClientPacket(rmCtrl))
        assertEquals(SecureUdpPacketType.RUST_MEDIA_CONTROL, decCtrl.metadata.type)
        assertArrayEquals(byteArrayOf(0x10, 0x03, 0x01), decCtrl.plaintext)

        assertEquals("https://ccvcv.top:39723", CloudAccountProtocol.normalizeApiBaseUrl("ccvcv.top"))
        assertEquals("http://192.168.10.5:39713", CloudAccountProtocol.normalizeApiBaseUrl("192.168.10.5:39713"))
        assertEquals("ccvcv.top", CloudAccountProtocol.formatServerAddressForInput("https://ccvcv.top:39723"))
        assertEquals(240, ExtendedMouseWheelPolicy.scaleWheelDelta(120, 200))
    }

    @Test
    fun test25_arcDeckDualStackAndAv1ProtocolCompatibility() = runTest {
        // 1. LAN discovery dual-stack parsing
        val newAdv = LanDiscoveryProtocol.parse("ARC_DECK:WorkPC|Windows%2011|3|abc1234567890def|eth0|Ethernet|k1")
        val altAdv = LanDiscoveryProtocol.parse("ARCDECK:WorkPC|Windows%2011|3|abc1234567890def|eth0|Ethernet|k1")
        val oldAdv = LanDiscoveryProtocol.parse("INTRA_DESK:WorkPC|Windows%2011|3|abc1234567890def|eth0|Ethernet|k1")
        assertEquals("WorkPC", newAdv?.deviceName)
        assertEquals(newAdv, altAdv)
        assertEquals(newAdv, oldAdv)

        // 2. Relay endpoint metadata dual-stack parsing
        val newMeta = InternetRegistryProtocol.parseRelayEndpointMetadata("ARCDECK_RELAY_ENDPOINTS_V1|1.2.3.4|5.6.7.8")
        val oldMeta = InternetRegistryProtocol.parseRelayEndpointMetadata("INTRADESK_RELAY_ENDPOINTS_V1|1.2.3.4|5.6.7.8")
        assertEquals(RelayEndpointMetadata("1.2.3.4", "5.6.7.8"), newMeta)
        assertEquals(newMeta, oldMeta)

        // 3. Dual-stack ALPN order
        assertArrayEquals(arrayOf("arcdeck-control/1", "intradesk-control/1"), SecureChannelPurpose.CONTROL.supportedAlpns)

        // 4. ArcDeck cert CN/SAN with preserved OID
        val devId = "aabbccdd11223344aabbccdd11223344"
        val cert = DeviceIdentityCertificateGenerator.generate(devId)
        val inspected = DeviceCertificateInspector.inspect(cert.certificateDer)
        assertEquals(devId, inspected.deviceId)
        val certStr = String(cert.certificateDer, Charsets.ISO_8859_1)
        assertTrue(certStr.contains("ArcDeck-Android-aabbccdd"))
        assertTrue(certStr.contains("arcdeck-$devId.local"))

        // 5. AV1 capability cmd=221/222 + OBU sequence header + CodecFlag=9
        val capMock = MockByteStream(byteArrayOf(221.toByte(), 254.toByte()))
        assertEquals(ControlServerEvent.ServerAv1Capability, ControlServerEventParser.readNextEvent(capMock))
        assertEquals(ControlServerEvent.ServerDisconnected, ControlServerEventParser.readNextEvent(capMock))
        assertArrayEquals(byteArrayOf(222.toByte()), ControlCommandEncoder.enableAv1Decode())
        val seqObu = byteArrayOf(0x0A, 0x03, 0x00, 0x00, 0x04)
        val av1Key = seqObu + byteArrayOf(0x32, 0x02, 0xAA.toByte(), 0xBB.toByte())
        assertArrayEquals(seqObu, Av1ObuParser.extractSequenceHeaderObu(av1Key))
        val tcpFrame = TcpVideoV1Frame(VideoCodecFlag.AV1_HARDWARE, 0u, av1Key)
        assertEquals(tcpFrame, TcpVideoV1Frame.read(MockByteStream(tcpFrame.encode())))
    }
}
