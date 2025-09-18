package simplertmp.io;

import net.ossrs.rtmp.BitrateManager;
import net.ossrs.rtmp.ConnectCheckerRtmp;
import net.ossrs.rtmp.CreateSSLSocket;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.Objects;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import simplertmp.CameraLog;
import simplertmp.RtmpPublisher;
import simplertmp.Util;
import simplertmp.amf.AmfMap;
import simplertmp.amf.AmfNull;
import simplertmp.amf.AmfNumber;
import simplertmp.amf.AmfObject;
import simplertmp.amf.AmfString;
import simplertmp.packets.Abort;
import simplertmp.packets.Audio;
import simplertmp.packets.Command;
import simplertmp.packets.Data;
import simplertmp.packets.Handshake;
import simplertmp.packets.RtmpPacket;
import simplertmp.packets.SetPeerBandwidth;
import simplertmp.packets.UserControl;
import simplertmp.packets.Video;
import simplertmp.packets.WindowAckSize;

/**
 * Main RTMP connection implementation class
 *
 * @author francois, leoma, pedro
 */
public class RtmpConnection implements RtmpPublisher {

    //private static final String TAG = "RtmpConnection";
    private static final Pattern rtmpUrlPattern =
            Pattern.compile("^rtmps?://([^/:]+)(?::(\\d+))*/([^/]+)/?([^*]*)$");

    private int port;
    private String host;
    private String appName;
    private String streamName;
    private String publishType;
    private String swfUrl;
    private String tcUrl;
    private String pageUrl;
    private Socket socket;
    private RtmpSessionInfo rtmpSessionInfo;
    private RtmpDecoder rtmpDecoder;
    private BufferedInputStream inputStream;
    private BufferedOutputStream outputStream;
    private Thread rxPacketHandler;
    private volatile boolean connected = false;
    private volatile boolean publishPermitted = false;
    private final Object connectingLock = new Object();
    private final Object publishLock = new Object();
    private int currentStreamId = 0;
    private int transactionIdCounter = 0;
    private int videoWidth;
    private int videoHeight;
    private int videoFramerate;
    private final ConnectCheckerRtmp connectCheckerRtmp;
    //for secure transport
    private boolean tlsEnabled;
    //for auth
    private String user = null;
    private String password = null;
    private String salt = null;
    private String challenge = null;
    private String opaque = null;
    private boolean onAuth = false;
    private String netConnectionDescription;
    private final BitrateManager bitrateManager;

    public RtmpConnection(ConnectCheckerRtmp connectCheckerRtmp) {
        this.connectCheckerRtmp = connectCheckerRtmp;
        bitrateManager = new BitrateManager(connectCheckerRtmp);
    }

    private void handshake(InputStream in, OutputStream out) throws IOException {
        Handshake handshake = new Handshake();
        handshake.writeC0(out);
        handshake.writeC1(out); // Write C1 without waiting for S0
        out.flush();
        handshake.readS0(in);
        handshake.readS1(in);
        handshake.writeC2(out);
        out.flush();
        handshake.readS2(in);
    }

    @Override
    public boolean connect(String url) {
        Matcher rtmpMatcher = rtmpUrlPattern.matcher(url);
        if (rtmpMatcher.matches()) {
            tlsEnabled = Objects.requireNonNull(rtmpMatcher.group(0)).startsWith("rtmps");
        } else {
            connectCheckerRtmp.onConnectionFailedRtmp(
                    "Endpoint malformed, should be: rtmp://ip:port/appname/streamname");
            return false;
        }

        swfUrl = "";
        pageUrl = "";
        host = rtmpMatcher.group(1);
        String portStr = rtmpMatcher.group(2);
        port = portStr != null ? Integer.parseInt(portStr) : 1935;
        appName = rtmpMatcher.group(3);
        streamName = rtmpMatcher.group(4);
        tcUrl = Objects.requireNonNull(rtmpMatcher.group(0)).substring(0, Objects.requireNonNull(rtmpMatcher.group(0)).length() - streamName.length());

        // socket connection
        CameraLog.getInstance().d("connect() called. Host: "
                + host
                + ", port: "
                + port
                + ", appName: "
                + appName
                + ", publishPath: "
                + streamName);
        rtmpSessionInfo = new RtmpSessionInfo();
        rtmpDecoder = new RtmpDecoder(rtmpSessionInfo);
        try {
            if (!tlsEnabled) {
                socket = new Socket();
                SocketAddress socketAddress = new InetSocketAddress(host, port);
                socket.connect(socketAddress, 5000);
            } else {
                socket = CreateSSLSocket.createSSlSocket(host, port);
                if (socket == null) throw new IOException("Socket creation failed");
            }
            inputStream = new BufferedInputStream(socket.getInputStream());
            outputStream = new BufferedOutputStream(socket.getOutputStream());
            CameraLog.getInstance().d("connect(): socket connection established, doing handhake...");
            handshake(inputStream, outputStream);
            CameraLog.getInstance().d("connect(): handshake done");
        } catch (IOException e) {
            CameraLog.getInstance().e("Error" + e);
            connectCheckerRtmp.onConnectionFailedRtmp("Connect error, " + e.getMessage());
            return false;
        }

        // Start the "main" handling thread
        rxPacketHandler = new Thread(new Runnable() {

            @Override
            public void run() {
                CameraLog.getInstance().d("starting main rx handler loop");
                handleRxPacketLoop();
            }
        });
        rxPacketHandler.start();
        return rtmpConnect();
    }

    private boolean rtmpConnect() {
        if (connected) {
            connectCheckerRtmp.onConnectionFailedRtmp("Already connected");
            return false;
        }

        if (user != null && password != null) {
            sendConnect("?authmod=adobe&user=" + user);
        } else {
            sendConnect("");
        }
        synchronized (connectingLock) {
            try {
                connectingLock.wait(5000);
            } catch (InterruptedException ex) {
                // do nothing
            }
        }
        if (!connected) {
            shutdown(true);
            connectCheckerRtmp.onConnectionFailedRtmp("Fail to connect, time out");
        }
        return connected;
    }

    private void sendConnect(String user) {
        ChunkStreamInfo.markSessionTimestampTx();
        CameraLog.getInstance().d("rtmpConnect(): Building 'connect' invoke packet");
        ChunkStreamInfo chunkStreamInfo =
                rtmpSessionInfo.getChunkStreamInfo(ChunkStreamInfo.RTMP_CID_OVER_STREAM);
        Command invoke = new Command("connect", ++transactionIdCounter, chunkStreamInfo);
        invoke.getHeader().setMessageStreamId(0);
        AmfObject args = new AmfObject();
        args.setProperty("app", appName + user);
        args.setProperty("flashVer", "FMLE/3.0 (compatible; Lavf57.56.101)");
        args.setProperty("swfUrl", swfUrl);
        args.setProperty("tcUrl", tcUrl + user);
        args.setProperty("fpad", false);
        args.setProperty("capabilities", 239);
        args.setProperty("audioCodecs", 3191);
        args.setProperty("videoCodecs", 252);
        args.setProperty("videoFunction", 1);
        args.setProperty("pageUrl", pageUrl);
        args.setProperty("objectEncoding", 0);
        invoke.addData(args);
        sendRtmpPacket(invoke);
    }

    private String getAuthUserResult(String user, String password, String salt,
                                     String challenge, String opaque) {
        String challenge2 = String.format("%08x", new Random().nextInt());
        String response = Util.stringToMD5BASE64(user + salt + password);
        if (!opaque.isEmpty()) {
            response += opaque;
        } else if (!challenge.isEmpty()) {
            response += challenge;
        }
        response = Util.stringToMD5BASE64(response + challenge2);
        String result =
                "?authmod=adobe&user=" + user + "&challenge=" + challenge2 + "&response=" + response;
        if (!opaque.isEmpty()) {
            result += "&opaque=" + opaque;
        }
        return result;
    }

    @Override
    public boolean publish(String type) {
        if (type == null) {
            connectCheckerRtmp.onConnectionFailedRtmp("Null publish type");
            return false;
        }
        publishType = type;
        return createStream();
    }

    private boolean createStream() {
        if (!connected || currentStreamId != 0) {
            connectCheckerRtmp.onConnectionFailedRtmp(
                    "Create stream failed, connected= " + connected + ", StreamId= " + currentStreamId);
            return false;
        }
        netConnectionDescription = null;

        CameraLog.getInstance().d("createStream(): Sending releaseStream command...");
        // transactionId == 2
        Command releaseStream = new Command("releaseStream", ++transactionIdCounter);
        releaseStream.getHeader().setChunkStreamId(ChunkStreamInfo.RTMP_CID_OVER_STREAM);
        releaseStream.addData(new AmfNull());  // command object: null for "createStream"
        releaseStream.addData(streamName);  // command object: null for "releaseStream"
        sendRtmpPacket(releaseStream);

        CameraLog.getInstance().d("createStream(): Sending FCPublish command...");
        // transactionId == 3
        Command FCPublish = new Command("FCPublish", ++transactionIdCounter);
        FCPublish.getHeader().setChunkStreamId(ChunkStreamInfo.RTMP_CID_OVER_STREAM);
        FCPublish.addData(new AmfNull());  // command object: null for "FCPublish"
        FCPublish.addData(streamName);
        sendRtmpPacket(FCPublish);

        CameraLog.getInstance().d("createStream(): Sending createStream command...");
        ChunkStreamInfo chunkStreamInfo =
                rtmpSessionInfo.getChunkStreamInfo(ChunkStreamInfo.RTMP_CID_OVER_CONNECTION);
        // transactionId == 4
        Command createStream = new Command("createStream", ++transactionIdCounter, chunkStreamInfo);
        createStream.addData(new AmfNull());  // command object: null for "createStream"
        sendRtmpPacket(createStream);

        // Waiting for "NetStream.Publish.Start" response.
        synchronized (publishLock) {
            try {
                publishLock.wait(5000);
            } catch (InterruptedException ex) {
                // do nothing
            }
        }
        if (!publishPermitted) {
            shutdown(true);
            if (netConnectionDescription != null && !netConnectionDescription.isEmpty()) {
                connectCheckerRtmp.onConnectionFailedRtmp(netConnectionDescription);
            } else {
                connectCheckerRtmp.onConnectionFailedRtmp(
                        "Error configure stream, publish permitted failed");
            }
        }
        return publishPermitted;
    }

    private void fmlePublish() {
        if (!connected || currentStreamId == 0) {
            CameraLog.getInstance().e("fmlePublish failed");
            return;
        }

        CameraLog.getInstance().d("fmlePublish(): Sending publish command...");
        Command publish = new Command("publish", 0);
        publish.getHeader().setChunkStreamId(ChunkStreamInfo.RTMP_CID_OVER_STREAM);
        publish.getHeader().setMessageStreamId(currentStreamId);
        publish.addData(new AmfNull());  // command object: null for "publish"
        publish.addData(streamName);
        publish.addData(publishType);
        sendRtmpPacket(publish);
    }

    private void onMetaData() {
        if (!connected || currentStreamId == 0) {
            CameraLog.getInstance().e("onMetaData failed");
            return;
        }

        CameraLog.getInstance().d("onMetaData(): Sending empty onMetaData...");
        Data metadata = new Data("@setDataFrame");
        metadata.getHeader().setMessageStreamId(currentStreamId);
        metadata.addData("onMetaData");
        AmfMap ecmaArray = new AmfMap();
        ecmaArray.setProperty("duration", 0);
        ecmaArray.setProperty("width", videoWidth);
        ecmaArray.setProperty("height", videoHeight);
        ecmaArray.setProperty("videocodecid", 7);
        ecmaArray.setProperty("framerate", videoFramerate);
        ecmaArray.setProperty("videodatarate", 0);
        // @see FLV video_file_format_spec_v10_1.pdf
        // According to E.4.2.1 AUDIODATA
        // "If the SoundFormat indicates AAC, the SoundType should be 1 (stereo) and the SoundRate should be 3 (44 kHz).
        // However, this does not mean that AAC audio in FLV is always stereo, 44 kHz data. Instead, the Flash Player ignores
        // these values and extracts the channel and sample rate data is encoded in the AAC bit stream."
        ecmaArray.setProperty("audiocodecid", 10);
        ecmaArray.setProperty("audiosamplerate", 44100);
        ecmaArray.setProperty("audiosamplesize", 16);
        ecmaArray.setProperty("audiodatarate", 0);
        ecmaArray.setProperty("stereo", true);
        ecmaArray.setProperty("filesize", 0);
        metadata.addData(ecmaArray);
        sendRtmpPacket(metadata);
    }

    @Override
    public void close() {
        if (socket != null) {
            closeStream();
        }
        shutdown(true);
    }

    private void closeStream() {
        if (!connected || currentStreamId == 0 || !publishPermitted) {
            CameraLog.getInstance().e("closeStream failed");
            return;
        }
        CameraLog.getInstance().d("closeStream(): setting current stream ID to 0");
        Command closeStream = new Command("closeStream", 0);
        closeStream.getHeader().setChunkStreamId(ChunkStreamInfo.RTMP_CID_OVER_STREAM);
        closeStream.getHeader().setMessageStreamId(currentStreamId);
        closeStream.addData(new AmfNull());
        sendRtmpPacket(closeStream);
    }

    private synchronized void shutdown(boolean r) {
        if (socket != null) {
            try {
                // It will raise EOFException in handleRxPacketThread
                socket.shutdownInput();
                // It will raise SocketException in sendRtmpPacket
                socket.shutdownOutput();
            } catch (IOException | UnsupportedOperationException e) {
                CameraLog.getInstance().e("Shutdown socket: " + e);
            }

            // shutdown rxPacketHandler
            if (rxPacketHandler != null) {
                rxPacketHandler.interrupt();
                try {
                    rxPacketHandler.join(100);
                } catch (InterruptedException ie) {
                    rxPacketHandler.interrupt();
                }
                rxPacketHandler = null;
            }

            // shutdown socket as well as its input and output stream
            try {
                socket.close();
                CameraLog.getInstance().d("socket closed");
            } catch (IOException ex) {
                CameraLog.getInstance().e("shutdown(): failed to close socket" + ex);
            }
        }

        if (r) {
            reset();
        }
    }

    private void reset() {
        connected = false;
        publishPermitted = false;
        netConnectionDescription = null;
        tcUrl = null;
        swfUrl = null;
        pageUrl = null;
        appName = null;
        streamName = null;
        publishType = null;
        currentStreamId = 0;
        transactionIdCounter = 0;
        socket = null;
        rtmpSessionInfo = null;
        user = null;
        password = null;
        salt = null;
        challenge = null;
        opaque = null;
    }

    @Override
    public void publishAudioData(byte[] data, int size, int dts) {
        if (data == null
                || data.length == 0
                || dts < 0
                || !connected
                || currentStreamId == 0
                || !publishPermitted) {
            return;
        }
        Audio audio = new Audio();
        audio.setData(data, size);
        audio.getHeader().setAbsoluteTimestamp(dts);
        audio.getHeader().setMessageStreamId(currentStreamId);
        sendRtmpPacket(audio);
        //bytes to bits
        //bitrateManager.calculateBitrate(size * 8);
        bitrateManager.calculateBitrate();
    }

    @Override
    public void publishVideoData(byte[] data, int size, int dts) {
        if (data == null
                || data.length == 0
                || dts < 0
                || !connected
                || currentStreamId == 0
                || !publishPermitted) {
            return;
        }
        Video video = new Video();
        video.setData(data, size);
        video.getHeader().setAbsoluteTimestamp(dts);
        video.getHeader().setMessageStreamId(currentStreamId);
        sendRtmpPacket(video);
        //bytes to bits
        //bitrateManager.calculateBitrate(size * 8);
        bitrateManager.calculateBitrate();
    }

    private void sendRtmpPacket(RtmpPacket rtmpPacket) {
        try {
            if (rtmpSessionInfo != null) {
                ChunkStreamInfo chunkStreamInfo =
                        rtmpSessionInfo.getChunkStreamInfo(rtmpPacket.getHeader().getChunkStreamId());
                chunkStreamInfo.setPrevHeaderTx(rtmpPacket.getHeader());
                if (!(rtmpPacket instanceof Video || rtmpPacket instanceof Audio)) {
                    rtmpPacket.getHeader()
                            .setAbsoluteTimestamp((int) chunkStreamInfo.markAbsoluteTimestampTx());
                }
                rtmpPacket.writeTo(outputStream, rtmpSessionInfo.getTxChunkSize(), chunkStreamInfo);
//      CameraLog.getInstance().d("wrote packet: " + rtmpPacket + ", size: " + rtmpPacket.getHeader().getPacketLength());
                if (rtmpSessionInfo != null && rtmpPacket != null && rtmpPacket instanceof Command) {
                    rtmpSessionInfo.addInvokedCommand(((Command) rtmpPacket).getTransactionId(),
                            ((Command) rtmpPacket).getCommandName());
                }
                outputStream.flush();
                //} catch (SocketException ignored) {
            }
        } catch (IOException ioe) {
            connectCheckerRtmp.onConnectionFailedRtmp("Error send packet: " + ioe.getMessage());
            CameraLog.getInstance().e("Caught IOException during write loop, shutting down: " + ioe.getMessage());
            Thread.currentThread().interrupt();
        }
    }

    private void handleRxPacketLoop() {
        // Handle all queued received RTMP packets
        while (!Thread.interrupted()) {
            try {
                // It will be blocked when no data in input stream buffer
                RtmpPacket rtmpPacket = rtmpDecoder.readPacket(inputStream);
                if (rtmpPacket != null) {
//          CameraLog.getInstance().d( "handleRxPacketLoop(): RTMP rx packet message type: " + rtmpPacket.getHeader().getMessageType());
                    switch (rtmpPacket.getHeader().getMessageType()) {
                        case ABORT:
                            rtmpSessionInfo.getChunkStreamInfo(((Abort) rtmpPacket).getChunkStreamId())
                                    .clearStoredChunks();
                            break;
                        case USER_CONTROL_MESSAGE:
                            UserControl user = (UserControl) rtmpPacket;
                            CameraLog.getInstance().i("handleRxPacketLoop(): user.getType(): " + user.getType());
                            switch (user.getType()) {
                                case STREAM_BEGIN:
                                    break;
                                case PING_REQUEST:
                                    ChunkStreamInfo channelInfo =
                                            rtmpSessionInfo.getChunkStreamInfo(ChunkStreamInfo.RTMP_CID_PROTOCOL_CONTROL);
                                    CameraLog.getInstance().d("handleRxPacketLoop(): Sending PONG reply..");
                                    UserControl pong = new UserControl(user, channelInfo);
                                    sendRtmpPacket(pong);
                                    break;
                                case STREAM_EOF:
                                    CameraLog.getInstance().i("handleRxPacketLoop(): Stream EOF reached, closing RTMP writer...");
                                    break;
                                default:
                                    // Ignore...
                                    CameraLog.getInstance().i("handleRxPacketLoop(): default, closing RTMP writer...");
                                    break;
                            }
                            break;
                        case WINDOW_ACKNOWLEDGEMENT_SIZE:
                            WindowAckSize windowAckSize = (WindowAckSize) rtmpPacket;
                            int size = windowAckSize.getAcknowledgementWindowSize();
                            CameraLog.getInstance().d("handleRxPacketLoop(): Setting acknowledgement window size: " + size);
                            rtmpSessionInfo.setAcknowledgmentWindowSize(size);
                            break;
                        case SET_PEER_BANDWIDTH:
                            SetPeerBandwidth bw = (SetPeerBandwidth) rtmpPacket;
                            rtmpSessionInfo.setAcknowledgmentWindowSize(bw.getAcknowledgementWindowSize());
                            int acknowledgementWindowsize = rtmpSessionInfo.getAcknowledgementWindowSize();
                            ChunkStreamInfo chunkStreamInfo =
                                    rtmpSessionInfo.getChunkStreamInfo(ChunkStreamInfo.RTMP_CID_PROTOCOL_CONTROL);
                            CameraLog.getInstance().d("handleRxPacketLoop(): Send acknowledgement window size: "
                                    + acknowledgementWindowsize);
                            sendRtmpPacket(new WindowAckSize(acknowledgementWindowsize, chunkStreamInfo));
                            // Set socket option. This line could produce bps calculation problems.
                            //socket.setSendBufferSize(acknowledgementWindowsize);
                            break;
                        case COMMAND_AMF0:
                            CameraLog.getInstance().i("handleRxPacketLoop(): COMMAND_AMF0");
                            handleRxInvoke((Command) rtmpPacket);
                            break;
                        default:
                            CameraLog.getInstance().w("handleRxPacketLoop(): Not handling unimplemented/unknown packet of type: "
                                    + rtmpPacket.getHeader().getMessageType());
                            break;
                    }
                }
            } catch (EOFException eof) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                connectCheckerRtmp.onConnectionFailedRtmp("Error reading packet: " + e.getMessage());
                CameraLog.getInstance().e("Caught SocketException while reading/decoding packet, shutting down: "
                        + e.getMessage());
                Thread.currentThread().interrupt();
            }
        }
    }

    private void handleRxInvoke(Command invoke) {
        String commandName = invoke.getCommandName();
        switch (commandName) {
            case "_error":
                try {
                    String description = ((AmfString) ((AmfObject) invoke.getData().get(1)).getProperty(
                            "description")).getValue();
                    CameraLog.getInstance().i(description);
                    if (description.contains("reason=authfailed")) {
                        connectCheckerRtmp.onAuthErrorRtmp();
                        connected = false;
                        synchronized (connectingLock) {
                            connectingLock.notifyAll();
                        }
                    } else if (user != null
                            && password != null
                            && description.contains("challenge=")
                            && description.contains("salt=")) {
                        onAuth = true;
                        try {
                            shutdown(false);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        rtmpSessionInfo = new RtmpSessionInfo();
                        rtmpDecoder = new RtmpDecoder(rtmpSessionInfo);
                        if (!tlsEnabled) {
                            socket = new Socket(host, port);
                        } else {
                            socket = CreateSSLSocket.createSSlSocket(host, port);
                            if (socket == null) throw new IOException("Socket creation failed");
                        }
                        inputStream = new BufferedInputStream(socket.getInputStream());
                        outputStream = new BufferedOutputStream(socket.getOutputStream());
                        CameraLog.getInstance().d("connect(): socket connection established, doing handshake...");
                        salt = Util.getSalt(description);
                        challenge = Util.getChallenge(description);
                        opaque = Util.getOpaque(description);
                        handshake(inputStream, outputStream);
                        rxPacketHandler = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handleRxPacketLoop();
                            }
                        });
                        rxPacketHandler.start();
                        sendConnect(getAuthUserResult(user, password, salt, challenge, opaque));
                    } else if (description.contains("code=403") && user == null || password == null) {
                        connectCheckerRtmp.onAuthErrorRtmp();
                        connected = false;
                        synchronized (connectingLock) {
                            connectingLock.notifyAll();
                        }
                    } else {
                        connectCheckerRtmp.onConnectionFailedRtmp(description);
                        connected = false;
                        synchronized (connectingLock) {
                            connectingLock.notifyAll();
                        }
                    }
                } catch (Exception e) {
                    connectCheckerRtmp.onConnectionFailedRtmp(Objects.requireNonNull(e.getMessage()));
                    connected = false;
                    synchronized (connectingLock) {
                        connectingLock.notifyAll();
                    }
                }
                break;
            case "_result":
                // This is the result of one of the methods invoked by us
                String method = rtmpSessionInfo.takeInvokedCommand(invoke.getTransactionId());

                CameraLog.getInstance().i("handleRxInvoke: Got result for invoked method: " + method);
                if ("connect".equals(method)) {
                    if (onAuth) {
                        connectCheckerRtmp.onAuthSuccessRtmp();
                        onAuth = false;
                    }
                    // Capture server ip/pid/id information if any
                    // We can now send createStream commands
                    connected = true;
                    synchronized (connectingLock) {
                        connectingLock.notifyAll();
                    }
                } else if ("createStream".contains(method)) {
                    // Get stream id
                    currentStreamId = (int) ((AmfNumber) invoke.getData().get(1)).getValue();
                    CameraLog.getInstance().d("handleRxInvoke(): Stream ID to publish: " + currentStreamId);
                    if (streamName != null && publishType != null) {
                        fmlePublish();
                    }
                } else if ("releaseStream".contains(method)) {
                    CameraLog.getInstance().d("handleRxInvoke(): 'releaseStream'");
                } else if ("FCPublish".contains(method)) {
                    CameraLog.getInstance().d("handleRxInvoke(): 'FCPublish'");
                } else {
                    CameraLog.getInstance().w("handleRxInvoke(): '_result' message received for unknown method: " + method);
                }
                break;
            case "onBWDone":
                CameraLog.getInstance().d("handleRxInvoke(): 'onBWDone'");
                break;
            case "onFCPublish":
                CameraLog.getInstance().d("handleRxInvoke(): 'onFCPublish'");
                break;
            case "onStatus":
                String code =
                        ((AmfString) ((AmfObject) invoke.getData().get(1)).getProperty("code")).getValue();
                CameraLog.getInstance().d("handleRxInvoke(): onStatus " + code);
                switch (code) {
                    case "NetStream.Publish.Start":
                        onMetaData();
                        // We can now publish AV data
                        publishPermitted = true;
                        synchronized (publishLock) {
                            publishLock.notifyAll();
                        }
                        break;
                    case "NetConnection.Connect.Rejected":
                        netConnectionDescription = ((AmfString) ((AmfObject) invoke.getData().get(1)).getProperty(
                                "description")).getValue();
                        publishPermitted = false;
                        synchronized (publishLock) {
                            publishLock.notifyAll();
                        }
                        break;
                    case "NetStream.Unpublish.Success":
                        connectCheckerRtmp.onConnectionFailedRtmp("Unpublish received");
                        break;
                }
                break;
            default:
                CameraLog.getInstance().e("handleRxInvoke(): Unknown/unhandled server invoke: " + invoke);
                break;
        }
    }

    @Override
    public void setVideoResolution(int width, int height, int framerate) {
        CameraLog.getInstance().e("Publish video width = " + width + ", height = " + height + ", framerate: " + framerate);
        videoWidth = width;
        videoHeight = height;
        videoFramerate = framerate;
    }

    @Override
    public void setAuthorization(String user, String password) {
        this.user = user;
        this.password = password;
    }
}
