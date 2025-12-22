import chat.GroupChat;
import chat.GroupMember;
import chat.Message;
import chat.User;

import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.PasswordAuthentication;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

public class TcpServer {
    public static void main(String[] args){
        System.out.println("DA");
        new Thread(TcpServer::tcpServer).start();
    }

    public static void tcpServer(){
        try(ServerSocket serverSocket = new ServerSocket(15555)){
            while (true){
                Socket clientSocket = serverSocket.accept();
                new Thread(()->handleConnectionSetup(clientSocket)).start();
            }
        } catch (IOException e) {
            System.out.println("TCP SERVER ERROR PORT 15555 MIGHT BE IN USE ");
            //throw new RuntimeException(e);
        }
    }

    public static void handleConnectionSetup(Socket clientSocket){
        ObjectOutputStream out = null;
        ObjectInputStream in = null;
        try{
            out = new ObjectOutputStream(clientSocket.getOutputStream());
            in = new ObjectInputStream(clientSocket.getInputStream());

            String request = (String)in.readObject();

            if(request.equalsIgnoreCase("GET_LOGIN")){
                ObjectOutputStream finalOut = out;
                ObjectInputStream finalIn = in;
                handleLogin(clientSocket, finalOut, finalIn);
            }
            else if(request.equalsIgnoreCase("GET_REGISTER")){
                ObjectOutputStream finalOut1 = out;
                ObjectInputStream finalIn1 = in;
                handleRegister(clientSocket, finalOut1, finalIn1);
            }
            else{
                clientSocket.close();
            }

        } catch (Exception e) {
            System.out.println("Connection setup failed: " + e.getMessage());
            try { clientSocket.close(); } catch (IOException ex) {}
        }
    }

    public static void handleClient(ClientHandler handler, GroupChat currentChat,
                                    List<GroupMember> currentMembers){

        System.out.println("--ENTERING HANDLE CLIENT--");
        currentMembers.stream().forEach(System.out::println);

        System.out.println("GROUP CHAT "+currentChat.toString());

        List<Message> chatMessages = Database.selectMessagesByGroup(currentChat.getId());

        System.out.println("GROUP MESSAGES ");
        chatMessages.stream().forEach(System.out::println);

        Socket socket = handler.socket;
        ObjectOutputStream out = handler.out;
        ObjectInputStream in = handler.in;
        try{
            System.out.println("Clint conectat " + handler.id);

            GroupMember friend = currentMembers.stream().filter(member ->
                    Integer.compare(member.getUserId(), handler.id) != 0).findFirst().orElse(null);

            System.out.println("GROUP MEMBER FRIEND " + friend);

            int friendId;
            if (friend != null) {
                friendId = friend.getUserId();
            } else {
                friendId = 0;
            }

            System.out.println("FRIEND ID " + friendId);

            System.out.println("--WAITING FOR REQUEST--");
            Object request = in.readObject();
            System.out.println("REQUEST "+request);
            Object response;

            if (((String) request).equalsIgnoreCase("GET_MESSAGES")) {
                out.writeObject(chatMessages);
                out.flush();
            }

            System.out.println("--WAITING FOR RESPONSE--");

            while (true) {
                Object msg;

                msg = in.readObject();
                if(msg instanceof byte[]) {
                    System.out.println("Received from client " + handler.id + ": " +
                            HexFormat.of().formatHex((byte[]) msg));

                    byte[] content = (byte[]) msg;
                    long timestamp = System.currentTimeMillis();

                    int insertedMessageId = Database.insertMessageReturningId(content, timestamp,
                            handler.id, currentChat.getId());

                    Message fullMessageSent = new Message(insertedMessageId, content, timestamp,
                            handler.id, currentChat.getId());

                    synchronized (clients) {
                        for (var c : clients) {
                            if (c.user.getId() == friendId) {
                                System.out.println("SENDING TO CLIENT " + c.user.getId());

                                c.out.writeObject(fullMessageSent);
                                c.out.flush();
                            }
                            else if(c.user.getId() == handler.id){
                                System.out.println("LOOPBACK MESSAGE TO CLIENT "+c.user.getId());

                                c.out.writeObject(fullMessageSent);
                                c.out.flush();
                            }
                        }
                    }
                }
                else if(msg instanceof String){
                    String command = (String)msg;

                    System.out.println("COMMAND "+command);

                    if(command.equalsIgnoreCase("PAUSE_CONVERSATION")) {
                        System.out.println("Client " + handler.id + " paused receiving.");

                        handler.out.writeObject("STOPPED_LISTENING");
                        handler.out.flush();

                        System.out.println("SERVER STOPPED LISTENING FOR MESSAGES ");

                        return;
                    } else if (command.startsWith("CMD_EDIT")) {
                        System.out.println("CMD_EDIT ENTER ");
                        int messageId = Integer.parseInt(command.split(",")[1]);
                        System.out.println("MESSAGE TO BE EDITED "+messageId);

                        Object newByteContent = in.readObject();

                        if(newByteContent instanceof byte[]){
                            boolean updated = Database.updateMessageById(messageId, (byte[])newByteContent);

                            if(updated) {
                                String broadcast = "BCST_EDIT," + messageId;
                                synchronized (clients) {
                                    for (var c : clients) {
                                        if (c.user.getId() == friendId || c.user.getId() == handler.id) {
                                            try {
                                                c.out.writeObject(broadcast);
                                                c.out.flush();

                                                c.out.writeObject(newByteContent);
                                                c.out.flush();
                                            } catch (Exception e) {
//                                            throw new RuntimeException(e);
                                                System.out.println("EXCEPTION EDIT MESSAGES ");
                                            }
                                        }
                                    }
                                }
                            }
                            else{
                                System.out.println("DATABASE EDIT ERROR ");
                            }
                        }
                    }
                    else if(command.startsWith("CMD_DELETE")){
                        System.out.println("CMD_DELETE ENTER ");
                        int messageId = Integer.parseInt(command.split(",")[1]);
                        System.out.println("MESSAGE ID TO BE DELETED "+messageId);

                        boolean deleted = Database.deleteMessageById(messageId);

                        if(deleted){
                            String broadcast = "BCST_DELETE,"+messageId;
                            System.out.println(broadcast);
                            synchronized (clients){
                                for(var c :clients){
                                    if(c.user.getId() == friendId || c.user.getId() == handler.id){
                                        try{
                                            c.out.writeObject(broadcast);
                                            c.out.flush();
                                        } catch (IOException e) {
//                                            throw new RuntimeException(e);
                                            System.out.println("EXCEPTION DELETE MESSAGES ");
                                        }
                                    }
                                }
                            }
                        }
                        else{
                            System.out.println("DATABASE DELETE ERROR ");
                        }
                    }
                }
            }
        } catch (IOException | ClassNotFoundException e) {
            System.out.println("Client disconnected or reset connection: " + handler.user.getUsername());
            synchronized (clients){
                clients.remove(handler);
            }
        }
    }

    public static void handleConversations(ClientHandler handler){
        List<GroupChat> currentUserGroupChats = Database.selectGroupChatsByUserId(handler.id);

        System.out.println("--ENTERING HANDLE CONVERSATIONS--");

        Socket socket = handler.socket;
        ObjectOutputStream out = handler.out;
        ObjectInputStream in = handler.in;
        try{
            Object request;
            request = in.readObject();

            System.out.println("READING FROM CLIENT "+handler.id);

            if(request instanceof String && ((String) request).equalsIgnoreCase
                    ("GET_CONVERSATIONS")){
                out.writeObject(currentUserGroupChats);
                out.flush();

                System.out.println("SENDING LIST GROUP CHAT "+currentUserGroupChats.size());
            }

            while (true) {

                request = in.readObject();
                System.out.println("SERVER RECEIVED: " + request);
                if (((String) request).split(",")[0].equalsIgnoreCase("GET_CONVERSATION")) {
                    System.out.println("----REQUEST CONVERSATION----");
                    System.out.println("WAITING for GET_CONVERSATION from client " + handler.id);

                    int groupId = Integer.parseInt(((String) request).split(",")[1]);

                    GroupChat currentGroupChat = currentUserGroupChats.stream().filter(groupChat ->
                            groupChat.getId() == groupId).findFirst().orElse(null);

                    System.out.println("USER GROUP CHAT " + currentGroupChat.toString());

                    if (currentGroupChat == null) {
                        out.writeObject("NOT_FOUND,404");
                        out.flush();

                        System.out.println("ENTER GROUP NOT FOUND ");
                    } else {
                        List<GroupMember> currentChatGroupMembers = Database.selectGroupMembersByChatId(groupId);

                        GroupMember userMember = currentChatGroupMembers.stream().filter(groupMember ->
                                groupMember.getUserId() == handler.id).findFirst().orElse(null);

                        System.out.println("ENTER GROUP FOUND ");

                        if (userMember == null) {
                            out.writeObject("GROUP_NOT_ALLOWED,201");
                            out.flush();

                            System.out.println("ENTER GROUP NOT ALLOWED ");
                        } else {
                            out.writeObject("OK,200");
                            out.flush();

                            System.out.println("ENTERING OK LOGIC ");

                            /*new Thread(() -> handleClient(handler, currentGroupChat, currentChatGroupMembers))
                                    .start();*/
                            //break;

                            handleClient(handler, currentGroupChat, currentChatGroupMembers);
                            currentUserGroupChats = Database.selectGroupChatsByUserId(handler.id);

                            System.out.println("--RETURN FROM HANDLE CONVERSATION--");

                            request = in.readObject();
                            if(request instanceof String && ((String) request).equalsIgnoreCase
                                    ("GET_CONVERSATIONS")){
                                out.writeObject(currentUserGroupChats);
                                out.flush();

                                System.out.println("SENDING LIST GROUP CHAT "+currentUserGroupChats.size());
                            }
                            System.out.println("FIRST REQUEST "+(String)request);
                        }
                    }
                } else if (((String) request).equalsIgnoreCase("ADD_CONVERSATION")) {
                    System.out.println("--ADD CONVERSATION LOGIC--");
                    List<String> users = Database.selectUsersAddConversation();
                    System.out.println("HANDLER ID " + handler.id);
                    users = users.stream().filter(user -> {
                        int uid = Integer.parseInt(user.split(",")[0]);
                        return uid != handler.id && uid != -1;
                    }).toList();

                    System.out.println("USERS ");
                    users.stream().forEach(System.out::println);

                    out.writeObject(users);
                    out.flush();

                    String newGroupChat = (String) in.readObject();

                    if (newGroupChat.equalsIgnoreCase("RST")) {
                        continue;
                    }

                    System.out.println("CLIENT NEW GROUP CHAT REQUEST " + newGroupChat);

                    int newGroupChatUserId = Integer.parseInt(newGroupChat.split(",")[0]);
                    String newGroupChatName = newGroupChat.split(",")[1];

                    //validare group
                    System.out.println("VALIDARE ");

                    List<GroupMember> myGroups = Database.selectGroupMembersByUserId(handler.id);
                    List<GroupMember> otherGroups = Database.selectGroupMembersByUserId(newGroupChatUserId);

                    List<Integer> commonGroupIds = myGroups.stream()
                            .map(GroupMember::getGroupId)
                            .filter(groupId -> otherGroups.stream()
                                    .anyMatch(gm -> gm.getGroupId() == groupId))
                            .toList();
                    ;

                    if (!commonGroupIds.isEmpty()) {
                        System.out.println("GROUP ALREADY EXISTING ");

                        out.writeObject("GROUP_EXISTS,201");
                        out.flush();

                    } else {
                        Database.insertGroupChat(newGroupChatName);

                        GroupChat newGroupChatDatabase = Database.selectGroupChatByName(newGroupChatName);

                        if (newGroupChatDatabase != null) {
                            int id = newGroupChatDatabase.getId();

                            Database.insertGroupMember(id, handler.id);
                            Database.insertGroupMember(id, newGroupChatUserId);
                        }

                        //revalidare currentUserGroupChats
                        currentUserGroupChats = Database.selectGroupChatsByUserId(handler.id);

                        out.writeObject(newGroupChatDatabase);
                        out.flush();
                    }
                } else if (((String) request).equalsIgnoreCase("LOGOUT")) {
                    System.out.println("Client logged out: " + handler.id);
                    synchronized (clients) {
                        clients.remove(handler);
                    }

                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                } else if (((String) request).split(",")[0].equalsIgnoreCase("DELETE")) {
                    int chatId = Integer.parseInt(((String) request).split(",")[1]);
                    boolean result = Database.deleteGroupChatTransactional(chatId);
                    if (result) {
                        out.writeObject("OK");
                        out.flush();
                    } else {
                        out.writeObject("NOT_EXECUTED");
                        out.flush();
                    }
                } else if (((String) request).split(",")[0].equalsIgnoreCase("UPDATE")) {
                    int chatId = Integer.parseInt(((String) request).split(",")[1]);
                    String newName = ((String) request).split(",")[2];

                    boolean result = Database.updateGroupChatName(chatId, newName);
                    if (result) {
                        out.writeObject("OK");
                        out.flush();
                    } else {
                        out.writeObject("NOT_FOUND");
                        out.flush();
                    }
                }
            }
        } catch (IOException e) {
            //throw new RuntimeException(e);
            synchronized (clients) {
                clients.remove(handler);
            }
            System.out.println("Client disconnected cleanly: " + handler.user.getUsername());
        } catch (ClassNotFoundException e) {
            //throw new RuntimeException(e);
            System.out.println("CLASS NOT FOUND IN HANDLE CONVERSATIONS ");
            synchronized (clients){
                clients.remove(handler);
            }
        }
    }

    public static void handleLogin(Socket socket, ObjectOutputStream out,
                                   ObjectInputStream in){
        try{
            System.out.println("CLIENT TRYING TO CONNECT "+socket.getInetAddress());

            while (true) {
                String loginCredentials = (String) in.readObject();
                String usernameCheck = loginCredentials.split(",")[0];
                String password = loginCredentials.split(",")[1];
                String response = "Login credentials invalid";

                System.out.println("Username check "+usernameCheck);
                System.out.println("Password "+password);

                User user = Database.selectUserByUsername(usernameCheck);
                if(user!=null) {
                    System.out.println("User " + user.getUsername());
                    System.out.println("Passord hash " + user.getPasswordHash());
                    System.out.println("Extern password hash " + PasswordUtils.hashPassword(password, user.getSalt()));
                }

                if (user == null) {
                    out.writeObject(response);
                    out.flush();
                } else {
                    if (usernameCheck.equals(user.getUsername())) {
                        if (PasswordUtils.verifyPassword(password, user.getSalt(), user.getPasswordHash())) {
                            ClientHandler existing = clients.stream().filter(entry->entry.user.getUsername().equals(usernameCheck))
                                    .findFirst().orElse(null);

                            if(existing!=null){
                                response = "User already logged ";
                                out.writeObject(response);
                                out.flush();
                                return;
                            }

                            //trimitere informatii user
                            out.writeObject(user);
                            out.flush();

                            //adaugare in client handler
                            ClientHandler handler = new ClientHandler(user, out, in, socket, user.getId());
                            synchronized (clients) {
                                clients.add(handler);
                            }

                             boolean ok = Database.insertUserLog(handler.id, "LOGGED_IN", System.currentTimeMillis(),
                                    handler.socket.getInetAddress().getHostAddress());

                             if(ok){
                                 System.out.println("LOG INSERTED ");
                             }
                             else{
                                 System.out.println("LOG FAILED ");
                             }

                            handleConversations(handler);
                            break;

                        } else {
                            out.writeObject(response);
                            out.flush();

                            boolean ok = Database.insertUserLog(-1 , "LOGIN_FAILED", System.currentTimeMillis(),
                                    socket.getInetAddress().getHostAddress());

                            if(ok){
                                System.out.println("LOG INSERTED ");
                            }
                            else{
                                System.out.println("LOG FAILED ");
                            }
                        }
                    } else {
                        out.writeObject(response);
                        out.flush();

                        boolean ok = Database.insertUserLog(-1 , "LOGIN_FAILED", System.currentTimeMillis(),
                                socket.getInetAddress().getHostAddress());

                        if(ok){
                            System.out.println("LOG INSERTED ");
                        }
                        else{
                            System.out.println("LOG FAILED ");
                        }
                    }
                }
            }

        } catch (IOException | ClassNotFoundException e) {
            System.out.println("Client disconnected or reset connection: guest user");
        }
    }

    public static void handleRegister(Socket socket, ObjectOutputStream out,
                                      ObjectInputStream in){
        try{
            System.out.println("CLIENT TRYING TO REGISTER "+socket.getInetAddress());

            while (true) {
                String response = "Username is already in use";
                String newCredentials = (String) in.readObject();

                String newUser = newCredentials.split(",")[0];
                String newPassword = newCredentials.split(",")[1];

                //check username
                User userData = Database.selectUserByUsername(newUser);

                if (userData != null) {
                    out.writeObject(response);
                    out.flush();

                    return;
                }
                else{
                    String newSalt = PasswordUtils.generateSalt(50);
                    String newHashedPassword = PasswordUtils.hashPassword(newPassword, newSalt);
                    Database.insertUser(newUser, newHashedPassword, newSalt, System.currentTimeMillis());

                    userData = Database.selectUserByUsername(newUser);

                    out.writeObject(userData);
                    out.flush();

                    ClientHandler handler = new ClientHandler(userData, out, in, socket, userData.getId());
                    synchronized (clients) {
                        clients.add(handler);
                    }

                    boolean ok = Database.insertUserLog(handler.id, "REGISTERED", System.currentTimeMillis(),
                            handler.socket.getInetAddress().getHostAddress());

                    if(ok){
                        System.out.println("LOG INSERTED ");
                    }
                    else{
                        System.out.println("LOG FAILED ");
                    }

                    handleConversations(handler);
                    break;
                }
            }
        } catch (IOException e) {
            //throw new RuntimeException(e);
            System.out.println("IO EXCEPTION HANDLE REGISTER ERROR ");
        } catch (ClassNotFoundException e) {
            //throw new RuntimeException(e);
            System.out.println("CLASS NOT FOUND HANDLE REGISTER ERROR ");
        }
    }

    static class ClientHandler{
        User user;
        ObjectOutputStream out;
        ObjectInputStream in;
        Socket socket;
        int id;

        public ClientHandler(User user, ObjectOutputStream out, ObjectInputStream in, Socket socket, int id) {
            this.user = user;
            this.out = out;
            this.in = in;
            this.socket = socket;
            this.id = id;
        }
    }
    static final List<ClientHandler> clients = new ArrayList<>();
}

