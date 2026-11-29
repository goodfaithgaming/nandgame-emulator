package coop;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import main.Emulator;

public class PythonCommunicationMain {

	public static void main(String[] args) throws IOException {
		Path path = Path.of(args[0]);
		int portNumber = Integer.parseInt(args[1]);
		try (
			ServerSocket serverSocket = new ServerSocket(portNumber);
			Socket clientSocket = serverSocket.accept();
			OutputStream out = clientSocket.getOutputStream();
			InputStream in = clientSocket.getInputStream();
		) {
			byte[] fileBytes = Files.readAllBytes(path);
	        
	        short[] program = new short[fileBytes.length/2];
	        ByteBuffer.wrap(fileBytes)
	           		  .order(ByteOrder.LITTLE_ENDIAN)
	           		  .asShortBuffer()
	           		  .get(program);
	        MessageFormatter formatter = new MessageFormatter(out, in);
	    	Emulator emul = new Emulator(program);
	    	emul.addMapping(formatter);
	    	long lastSleep = System.nanoTime();
	    	while (formatter.isExiting() != true) {
	    		if (formatter.isRunning() != true) {
	    			formatter.blockUntilNotice();
	    		}
	    		else {
	    			emul.step();
					formatter.tick();
					long nextCycleTime = lastSleep + formatter.getTickNanos();
					// System.out.printf("sleeping for %d nanoseconds%n", nextCycleTime - System.nanoTime());
	    			while (nextCycleTime > System.nanoTime()) {
	    				try {
							Thread.sleep(0,Math.clamp(nextCycleTime - System.nanoTime(), 0, 999_999));
						} catch (InterruptedException e) {}
	    			}
	    		}
	    		lastSleep = System.nanoTime();
	    	}
		
		}
		
	}

}
