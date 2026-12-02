/*
 * Packet format: 
 * Outgoing:
 *   - `strm[address<2>][value<2>]`: set mapped memory at [address] to [value]
 *   - `gtrm[address<2>]\NUL\NUL:`: get mapped memory value at [address].
 * 
 * Incoming:
 *   - `halt\NUL\NUL\NUL\NUL`: switches emulator to halted state
 *   - `rnvm\NUL\NUL\NUL\NUL`: switches emulator to running state
 *   - `gtrm[address<2>][value<2>]`: response to gtrm, giving emulator the value from the memory address
 *   - `clck[float speed<4>]`: set clock speed to [speed] Hz, negative speed removes speed cap
 *   - `step[steps<4>]`: halt the processor in [steps] clock cycles (regardless of other state changes); `step[int 0]` removes halting timer, but does not affect running state
 *   - `adrg[start<2>][end<2>]`: adds a memory-mapped range from [start] to [end]; please refrain from making end come before start, or from mapping high numbers of ranges
 *   - `adwo[start<2>][end<2>]`: adds a watch-only memory-mapped range from [start] to [end]
 *   - `clrm\NUL\NUL\NUL\NUL`: removes all memory-mapped ranges
 *   - `exit\NUL\NUL\NUL\NUL`: cause the emulator to exit. No further packets will be read or sent.
 * 
 * NUL is required to be zero per spec, but is not enforced at runtime.
 * 
 */

package coop;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import main.Peripheral;

public class MessageFormatter implements Peripheral {
	private OutputStream outbound;
	private InputStream inbound;
	private boolean running;
	private boolean exiting;
	private float clockSpeed;
	private int haltTimer;
	private List<short[]> mapping;
	private List<short[]> mappingWO;
	public MessageFormatter(OutputStream outbound, InputStream inbound) {
		this.outbound = outbound;
		this.inbound = inbound;
		this.running = false;
		this.exiting = false;
		this.clockSpeed = (float)10.0;
		this.haltTimer = 0;
		this.mapping = new ArrayList<short[]>();
		this.mappingWO = new ArrayList<short[]>();
	}
	
	@Override
	public void setMem(short address, short value) {
		String message = "strm";
		
		ByteBuffer buffer = ByteBuffer.allocate(8);
		buffer.put(message.getBytes(StandardCharsets.US_ASCII));
		buffer.putShort(address);
		buffer.putShort(value);
		try {
			this.outbound.write(buffer.array());
		} catch (IOException e) {
			e.printStackTrace();
			this.exiting = true;
		}
	}
	
	@Override
	public short getMem(short address) {
		String message = "gtrm";
		
		ByteBuffer buffer = ByteBuffer.allocate(8);
		buffer.put(message.getBytes(StandardCharsets.US_ASCII));
		buffer.putShort(address);
		buffer.putShort((short)0);
		try {
			this.outbound.write(buffer.array());
			return getReply(message);
		} catch (IOException e) {
			e.printStackTrace();
			this.exiting = true;
			return (short)0;
		}
	}
	
	private short getReply(String message) throws IOException {
		while (true) {
			byte[] messageType = this.inbound.readNBytes(4);
			byte[] messageArgs = this.inbound.readNBytes(4);
			byte[] messageBytes = message.getBytes(StandardCharsets.US_ASCII);
			
			boolean match = true;
			for (int i = 0; i < messageType.length; i++) {
				if (messageType[i] != messageBytes[i]) {
					match = false;
				}
			}
			
			if (match) {
				return ByteBuffer.wrap(messageArgs)
						.order(ByteOrder.BIG_ENDIAN)
						.getShort(2);
			}
			else {
				this.read(messageType, messageArgs);
			}
		}
		
	}
	
	public void tick() throws IOException {
		while (this.inbound.available() >= 8) {
			byte[] messageType = this.inbound.readNBytes(4);
			byte[] messageArgs = this.inbound.readNBytes(4);
			this.read(messageType, messageArgs);
		}
		if (this.haltTimer > 0) {
			this.haltTimer--;
			if (this.haltTimer == 0) {
				this.running = false;
			}
		}
	}
	
	public void blockUntilNotice() throws IOException {
		byte[] messageType = this.inbound.readNBytes(4);
		byte[] messageArgs = this.inbound.readNBytes(4);
		this.read(messageType, messageArgs);
	}
	
	private void read(byte[] messageType, byte[] messageArgs) {
		String messageSignature = "";
		for (int i = 0; i < messageType.length; i++) {
			messageSignature += (char)messageType[i];
		}
		
		switch (messageSignature) {
		case "halt":
			this.running = false;
			break;
		
		case "rnvm":
			this.running = true;
			break;
		
		case "clck":
			this.clockSpeed = ByteBuffer.wrap(messageArgs)
					.order(ByteOrder.BIG_ENDIAN)
					.getFloat();
			break;
		
		case "step":
			this.haltTimer = ByteBuffer.wrap(messageArgs)
					.order(ByteOrder.BIG_ENDIAN)
					.getInt();
			break;
		
		case "adrg":
			ByteBuffer args = ByteBuffer.wrap(messageArgs);
			args.order(ByteOrder.BIG_ENDIAN);
			short[] range = {args.getShort(), args.getShort()};
			this.mapping.add(range);
			break;
		
		case "adwo":
			ByteBuffer woArgs = ByteBuffer.wrap(messageArgs);
			woArgs.order(ByteOrder.BIG_ENDIAN);
			short[] woRange = {woArgs.getShort(), woArgs.getShort()};
			this.mappingWO.add(woRange);
			break;
			
		case "clrm":
			this.mapping = new ArrayList<short[]>();
			this.mappingWO = new ArrayList<short[]>();
			break;
		
		case "exit":
			this.exiting = true;
			break;
		
		default:
			break;
		}
	}

	public boolean isRunning() {
		return running;
	}

	public float getClockSpeed() {
		return clockSpeed;
	}
	
	public long getTickNanos() {
		if (clockSpeed <= 0) {
			return 0;
		}
		return (1_000_000_000L)/((long)clockSpeed);
	}

	public int getHaltTimer() {
		return haltTimer;
	}

	public boolean isExiting() {
		return exiting;
	}
	
	@Override
	public boolean inRange(short address) {
		for (short[] block : this.mapping) {
			if (((address & 0xFFFF) <= (block[1] & 0xFFFF)) && ((address & 0xFFFF) >= (block[0] & 0xFFFF))) {
				return true;
			}
		}
		return false;
	}
	
	@Override
	public boolean watchOnly(short address) {
		for (short[] block : this.mappingWO) {
			if (((address & 0xFFFF) <= (block[1] & 0xFFFF)) && ((address & 0xFFFF) >= (block[0] & 0xFFFF))) {
				return true;
			}
		}
		return false;
	}
	
}
