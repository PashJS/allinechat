const io = require('socket.io-client');
const http = require('http');

const username = 'testuser1';
const recipient = 'testuser2';

const socket = io('http://ORIGIN_SERVER_IP:5000', { query: `userId=${username}` });

socket.on('connect', () => {
    console.log('connected');
    socket.emit('send_message', {
        sender: username,
        recipient: recipient,
        text: 'hello'
    });
});

socket.on('new_message', (msg) => {
    console.log('new message received:', msg);
    // After sending, let's fetch /chats
    http.get(`http://ORIGIN_SERVER_IP:5000/chats?username=${username}`, res => {
        let data = '';
        res.on('data', chunk => data += chunk);
        res.on('end', () => {
            console.log('chats for testuser1:', data);
            
            http.get(`http://ORIGIN_SERVER_IP:5000/requests?username=${recipient}`, res2 => {
                let data2 = '';
                res2.on('data', chunk => data2 += chunk);
                res2.on('end', () => {
                    console.log('requests for testuser2:', data2);
                    process.exit(0);
                });
            });
        });
    });
});
