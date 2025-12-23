import chat.*;
import com.google.gson.Gson;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

public class TcpServer {
    public static final List<ClientHandler> clients = new ArrayList<>();
    public static final Gson gson = new Gson();

    public static void main(String[] args){
        System.out.println("DA");
        new Thread(TcpServer::tcpServer).start();
    }

    public static void tcpServer(){
        try(ServerSocket serverSocket = new ServerSocket(15555)){
            while (true){
                Socket clientSocket = serverSocket.accept();
                System.out.println("Client conectat: " + clientSocket.getInetAddress());

                ClientHandler handler = new ClientHandler(clientSocket);
                new Thread(handler).start();
            }
        } catch (IOException e) {
//            throw new RuntimeException(e);
            System.out.println("EROARE PORT 15555: " + e.getMessage());
        }
    }

    static class ClientHandler implements Runnable{
        private Socket socket;
        private ObjectOutputStream out;
        private ObjectInputStream in;

        private User currentUser = null;
        private int currentChatId = -1;
        private boolean isRunning = true;

        public ClientHandler(Socket socket) {
            this.socket = socket;
            try{
                this.out = new ObjectOutputStream(socket.getOutputStream());
                this.in = new ObjectInputStream(socket.getInputStream());
            } catch (IOException e) {
//                throw new RuntimeException(e);
                e.printStackTrace();
            }
        }

        @Override
        public void run() {
            try {
                while (isRunning) {
                    String jsonRequest = (String) in.readObject();

                    NetworkPacket packet = NetworkPacket.fromJson(jsonRequest);
                    System.out.println("PACHET PRIMIT "+packet.toJson());

                    switch (packet.getType()) {

                        case LOGIN_REQUEST:
                            handleLogin(packet);
                            break;

                        case REGISTER_REQUEST:
                            handleRegister(packet);
                            break;

                        case GET_CHATS_REQUEST:
                            handleGetChats();
                            break;

                        case GET_USERS_REQUEST:
                            handleGetUsersForAdd();
                            break;

                        case CREATE_CHAT_REQUEST:
                            handleCreateChat(packet);
                            break;

                        case DELETE_CHAT_REQUEST:
                            handleDeleteChat(packet);
                            break;

                        case RENAME_CHAT_REQUEST:
                            handleRenameChat(packet);
                            break;

                        case ENTER_CHAT_REQUEST:
                            handleEnterChat(packet);
                            break;

                        case EXIT_CHAT_REQUEST:
                            this.currentChatId = -1;
                            sendPacket(PacketType.EXIT_CHAT_RESPONSE, "BYE");
                            System.out.println("User " + currentUser.getUsername() + " a iesit in meniu.");
                            break;

                        case SEND_MESSAGE:
                            handleSendMessage(packet);
                            break;

                        case EDIT_MESSAGE_REQUEST:
                            handleEditMessage(packet);
                            break;

                        case DELETE_MESSAGE_REQUEST:
                            handleDeleteMessage(packet);
                            break;

                        case LOGOUT:
                            disconnect();
                            break;

                        default:
                            System.out.println("Tip pachet necunoscut: " + packet.getType());
                    }
                }
            } catch (Exception e) {
                System.out.println("Client deconectat sau eroare: " + e.getMessage());
                disconnect();
            }
        }

        private void handleLogin(NetworkPacket packet) throws IOException {
            ChatDtos.AuthDto dto = gson.fromJson(packet.getPayload(), ChatDtos.AuthDto.class);

            User user = Database.selectUserByUsername(dto.username);

            if (user != null && PasswordUtils.verifyPassword(dto.password, user.getSalt(), user.getPasswordHash())) {

                synchronized (clients) {
                    for (ClientHandler c : clients) {
                        if (c.currentUser != null && c.currentUser.getId() == user.getId()) {
                            sendPacket(PacketType.LOGIN_RESPONSE, "User already logged in");
                            Database.insertUserLog(user.getId(), "LOGIN_FAILED_DOUBLE", System.currentTimeMillis(), socket.getInetAddress().getHostAddress());
                            return;
                        }
                    }
                }

                this.currentUser = user;
                synchronized (clients) {
                    clients.add(this);
                }

                Database.insertUserLog(user.getId(), "LOGGED_IN", System.currentTimeMillis(), socket.getInetAddress().getHostAddress());
                sendPacket(PacketType.LOGIN_RESPONSE, user);

            } else {
                sendPacket(PacketType.LOGIN_RESPONSE, "Login failed");
                Database.insertUserLog(-1, "LOGIN_FAILED", System.currentTimeMillis(), socket.getInetAddress().getHostAddress());
            }
        }

        private void handleRegister(NetworkPacket packet) throws IOException {
            ChatDtos.AuthDto dto = gson.fromJson(packet.getPayload(), ChatDtos.AuthDto.class);

            User existing = Database.selectUserByUsername(dto.username);
            if (existing != null) {
                sendPacket(PacketType.REGISTER_RESPONSE, "Username already in use");
                return;
            }

            String salt = PasswordUtils.generateSalt(50);
            String hash = PasswordUtils.hashPassword(dto.password, salt);

            Database.insertUser(dto.username, hash, salt, System.currentTimeMillis());
            User newUser = Database.selectUserByUsername(dto.username);

            this.currentUser = newUser;
            synchronized (clients) {
                clients.add(this);
            }
            Database.insertUserLog(newUser.getId(), "REGISTERED", System.currentTimeMillis(), socket.getInetAddress().getHostAddress());

            sendPacket(PacketType.REGISTER_RESPONSE, newUser);
        }

        private void handleGetChats() throws IOException {
            if (currentUser == null) return;
            List<GroupChat> chats = Database.selectGroupChatsByUserId(currentUser.getId());
            sendPacket(PacketType.GET_CHATS_RESPONSE, chats);
        }

        private void handleGetUsersForAdd() throws IOException {
            List<String> rawUsers = Database.selectUsersAddConversation();
            List<String> filtered = new ArrayList<>();

            for (String u : rawUsers) {
                int uid = Integer.parseInt(u.split(",")[0]);
                if (uid != currentUser.getId() && uid != -1) {
                    filtered.add(u);
                }
            }
            sendPacket(PacketType.GET_USERS_RESPONSE, filtered);
        }

        private void handleCreateChat(NetworkPacket packet) throws IOException {
            ChatDtos.CreateGroupDto dto = gson.fromJson(packet.getPayload(), ChatDtos.CreateGroupDto.class);

            List<GroupMember> myGroups = Database.selectGroupMembersByUserId(currentUser.getId());
            List<GroupMember> otherGroups = Database.selectGroupMembersByUserId(dto.targetUserId);

            boolean exists = myGroups.stream()
                    .anyMatch(mg -> otherGroups.stream().anyMatch(og -> og.getGroupId() == mg.getGroupId()));

            if (exists) {
                sendPacket(PacketType.CREATE_CHAT_RESPONSE, "GROUP_EXISTS");
            } else {
                Database.insertGroupChat(dto.groupName);
                GroupChat newChat = Database.selectGroupChatByName(dto.groupName);

                if (newChat != null) {
                    Database.insertGroupMember(newChat.getId(), currentUser.getId());
                    Database.insertGroupMember(newChat.getId(), dto.targetUserId);
                    sendPacket(PacketType.CREATE_CHAT_RESPONSE, newChat);
                } else {
                    sendPacket(PacketType.CREATE_CHAT_RESPONSE, "DB_ERROR");
                }
            }
        }

        private void handleRenameChat(NetworkPacket packet) throws IOException {
            ChatDtos.RenameGroupDto dto = gson.fromJson(packet.getPayload(), ChatDtos.RenameGroupDto.class);
            Database.updateGroupChatName(dto.chatId, dto.newName);
            sendPacket(PacketType.RENAME_CHAT_RESPONSE, "OK");
        }

        private void handleDeleteChat(NetworkPacket packet) throws IOException {
            int chatId = gson.fromJson(packet.getPayload(), Integer.class);
            Database.deleteGroupChatTransactional(chatId);
            sendPacket(PacketType.DELETE_CHAT_RESPONSE, "OK");
        }

        private void handleEnterChat(NetworkPacket packet) throws IOException {
            int chatId = gson.fromJson(packet.getPayload(), Integer.class);

            List<GroupMember> members = Database.selectGroupMembersByChatId(chatId);
            boolean isMember = members.stream().anyMatch(m -> m.getUserId() == currentUser.getId());

            if (!isMember) {
                sendPacket(PacketType.ENTER_CHAT_RESPONSE, "ACCESS_DENIED");
                return;
            }

            this.currentChatId = chatId;
            sendPacket(PacketType.ENTER_CHAT_RESPONSE, "OK");

            List<Message> history = Database.selectMessagesByGroup(chatId);
            NetworkPacket historyPacket = new NetworkPacket(PacketType.GET_MESSAGES_RESPONSE, currentUser.getId(), history);
            sendDirectPacket(historyPacket);
        }

        private void handleSendMessage(NetworkPacket packet) throws IOException {
            Message receivedMsg = gson.fromJson(packet.getPayload(), Message.class);

            if (currentChatId == -1) return;

            long timestamp = System.currentTimeMillis();

            int msgId = Database.insertMessageReturningId(
                    receivedMsg.getContent(),
                    timestamp,
                    currentUser.getId(),
                    currentChatId
            );

            Message fullMsg = new Message(msgId, receivedMsg.getContent(), timestamp, currentUser.getId(), currentChatId);

            broadcastToPartner(currentChatId, PacketType.RECEIVE_MESSAGE, fullMsg);

            NetworkPacket selfPacket = new NetworkPacket(PacketType.RECEIVE_MESSAGE, currentUser.getId(), fullMsg);
            sendDirectPacket(selfPacket);
        }

        private void handleEditMessage(NetworkPacket packet) throws IOException {
            ChatDtos.EditMessageDto dto = gson.fromJson(packet.getPayload(), ChatDtos.EditMessageDto.class);

            if (Database.updateMessageById(dto.messageId, dto.newContent)) {
                if (currentChatId != -1) {
                    broadcastToPartner(currentChatId, PacketType.EDIT_MESSAGE_BROADCAST, dto);

                    NetworkPacket selfPacket = new NetworkPacket(PacketType.EDIT_MESSAGE_BROADCAST, currentUser.getId(), dto);
                    sendDirectPacket(selfPacket);
                }
            }
        }

        private void handleDeleteMessage(NetworkPacket packet) throws IOException {
            int msgId = gson.fromJson(packet.getPayload(), Integer.class);

            if (Database.deleteMessageById(msgId)) {
                if (currentChatId != -1) {
                    broadcastToPartner(currentChatId, PacketType.DELETE_MESSAGE_BROADCAST, msgId);

                    NetworkPacket selfPacket = new NetworkPacket(PacketType.DELETE_MESSAGE_BROADCAST, currentUser.getId(), msgId);
                    sendDirectPacket(selfPacket);
                }
            }
        }

        private void sendPacket(PacketType type, Object payload) throws IOException {
            int myId = (currentUser != null) ? currentUser.getId() : 0;
            NetworkPacket p = new NetworkPacket(type, myId, payload);
            sendDirectPacket(p);
        }

        private void sendDirectPacket(NetworkPacket p) throws IOException {
            out.writeObject(p.toJson());
            out.flush();
        }

        private void broadcastToPartner(int chatId, PacketType type, Object payload) {
            List<GroupMember> members = Database.selectGroupMembersByChatId(chatId);

            int partnerId = -1;
            for (GroupMember m : members) {
                if (m.getUserId() != currentUser.getId()) {
                    partnerId = m.getUserId();
                    break;
                }
            }

            if (partnerId != -1) {
                synchronized (clients) {
                    for (ClientHandler client : clients) {
                        if (client.currentUser != null && client.currentUser.getId() == partnerId) {
                            try {
                                NetworkPacket p = new NetworkPacket(type, currentUser.getId(), payload);
                                client.sendDirectPacket(p);
                            } catch (IOException e) {
                                System.out.println("Eroare trimitere catre partner.");
                            }
                            break;
                        }
                    }
                }
            }
        }

        private void disconnect() {
            isRunning = false;
            synchronized (clients) {
                clients.remove(this);
            }
            try { socket.close(); } catch (IOException e) {}
            System.out.println("Client deconectat.");
        }
    }
}
