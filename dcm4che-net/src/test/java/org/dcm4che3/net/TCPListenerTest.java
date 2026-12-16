/* ***** BEGIN LICENSE BLOCK *****
 * Version: MPL 1.1/GPL 2.0/LGPL 2.1
 *
 * The contents of this file are subject to the Mozilla Public License Version
 * 1.1 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * http://www.mozilla.org/MPL/
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
 * for the specific language governing rights and limitations under the
 * License.
 *
 * The Original Code is part of dcm4che, an implementation of DICOM(TM) in
 * Java(TM), hosted at https://github.com/dcm4che.
 *
 * The Initial Developer of the Original Code is
 * Agfa Healthcare.
 * Portions created by the Initial Developer are Copyright (C) 2026
 * the Initial Developer. All Rights Reserved.
 *
 * Contributor(s):
 * See @authors listed below
 *
 * Alternatively, the contents of this file may be used under the terms of
 * either the GNU General Public License Version 2 or later (the "GPL"), or
 * the GNU Lesser General Public License Version 2.1 or later (the "LGPL"),
 * in which case the provisions of the GPL or the LGPL are applicable instead
 * of those above. If you wish to allow use of your version of this file only
 * under the terms of either the GPL or the LGPL, and not to allow others to
 * use your version of this file under the terms of the MPL, indicate your
 * decision by deleting the provisions above and replace them with the notice
 * and other provisions required by the GPL or the LGPL. If you do not delete
 * the provisions above, a recipient may use your version of this file under
 * the terms of any one of the MPL, the GPL or the LGPL.
 *
 * ***** END LICENSE BLOCK ***** */
package org.dcm4che3.net;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests that {@link TCPListener#close()} returns only after the listener thread has left
 * {@link ServerSocket#accept()}, so that the port can be bound again immediately.
 * <p>
 * On Linux the JDK releases a server socket only when the last thread blocked in
 * {@code accept()} on it returns; binding the same port before that fails with
 * {@code EADDRINUSE}. On Windows {@code closesocket()} releases the port at once, so the rebind
 * test only detects a regression when run on Linux, while the stack-trace assertions hold on
 * every platform.
 *
 * @author Kurt Huber
 */
public class TCPListenerTest {

    private static final long ACCEPT_WAIT_MS = 5000;
    private static final int REBIND_ITERATIONS = 100;

    private final AtomicReference<Thread> listenerThread = new AtomicReference<>();
    private Connection connection;

    @Before
    public void setUp() throws IOException {
        Device device = new Device("tcp-listener-test");
        device.setExecutor(command -> {
            Thread thread = new Thread(command, "tcp-listener-test");
            thread.setDaemon(true);
            listenerThread.set(thread);
            thread.start();
        });
        connection = new Connection("dicom", InetAddress.getLoopbackAddress().getHostAddress(), freePort());
        device.addConnection(connection);
    }

    @After
    public void tearDown() {
        Thread.interrupted();
        connection.unbind();
    }

    @Test
    public void close_ListenerThreadHasLeftAccept_GivenListenerBlockedInAccept() throws Exception {
        connection.bind();
        Thread acceptor = awaitBlockedInAccept();

        connection.unbind();

        assertFalse("listener thread still in ServerSocket.accept() after close()", isInAccept(acceptor));
    }

    @Test
    public void close_WaitsAndRestoresInterruptFlag_GivenCallerAlreadyInterrupted() throws Exception {
        connection.bind();
        Thread acceptor = awaitBlockedInAccept();

        Thread.currentThread().interrupt();
        connection.unbind();

        assertTrue("interrupt flag not restored after close()", Thread.interrupted());
        assertFalse("listener thread still in ServerSocket.accept() after close()", isInAccept(acceptor));
    }

    @Test
    public void rebind_BindsSamePortAgain_GivenListenerBlockedInAccept() throws Exception {
        connection.bind();
        for (int i = 0; i < REBIND_ITERATIONS; i++) {
            awaitBlockedInAccept();
            try {
                connection.rebind();
            } catch (IOException e) {
                throw new AssertionError("rebind " + i + " of port " + connection.getPort() + " failed", e);
            }
        }
    }

    private Thread awaitBlockedInAccept() throws InterruptedException {
        long deadline = System.currentTimeMillis() + ACCEPT_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            Thread thread = listenerThread.get();
            if (thread != null && isInAccept(thread)) {
                return thread;
            }
            Thread.sleep(5);
        }
        fail("listener thread did not enter ServerSocket.accept() within " + ACCEPT_WAIT_MS + " ms");
        return null;
    }

    private static boolean isInAccept(Thread t) {
        for (StackTraceElement frame : t.getStackTrace()) {
            if (ServerSocket.class.getName().equals(frame.getClassName())
                    && "accept".equals(frame.getMethodName())) {
                return true;
            }
        }
        return false;
    }

    private static int freePort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return ss.getLocalPort();
        }
    }
}
