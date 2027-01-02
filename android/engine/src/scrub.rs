// A TV that, as an LG, answers "Play" only once it has enough of the music. Part of dlna.rs in tests.
use std::net::TcpListener;

use super::*;

fn asked(tcp: &mut TcpStream) -> String {
    let (mut got, mut buf) = (Vec::new(), [0u8; 4096]);
    loop {
        let text = String::from_utf8_lossy(&got).into_owned();
        if let Some((head, body)) = text.split_once("\r\n\r\n") {
            let len = head.lines().find_map(|l| l.strip_prefix("CONTENT-LENGTH: ")).map_or(0, |n| n.parse().unwrap());
            if body.len() >= len {
                return text;
            }
        }
        let n = tcp.read(&mut buf).unwrap();
        assert!(n > 0, "cut short: {text}");
        got.extend_from_slice(&buf[..n]);
    }
}

fn say(tcp: &mut TcpStream, status: &str, body: &str) {
    let _ = write!(tcp, "HTTP/1.1 {status}\r\nContent-Length: {}\r\n\r\n{body}", body.len());
}

// Turns down the first `busy` times it's told to play.
fn tv(mut busy: usize) -> Speaker {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let addr = listener.local_addr().unwrap();
    std::thread::spawn(move || {
        let (mut url, mut late) = (String::new(), Vec::new());
        for tcp in listener.incoming() {
            let mut tcp = tcp.unwrap();
            let text = asked(&mut tcp);
            if text.contains("#SetAVTransportURI\"") {
                url = value(text.split_once("\r\n\r\n").unwrap().1, "CurrentURI").unwrap();
                say(&mut tcp, "200 OK", "<ok/>");
            } else if !text.contains("#Play\"") {
                say(&mut tcp, "200 OK", "<ok/>");
            } else if busy > 0 {
                busy -= 1;
                say(&mut tcp, "500 Internal Server Error", "<e><errorCode>701</errorCode></e>");
            } else {
                let at = Url::parse(&url).unwrap();
                let mut music = TcpStream::connect((Ipv4Addr::LOCALHOST, at.port().unwrap())).unwrap();
                write!(music, "GET {} HTTP/1.1\r\n\r\n", at.path()).unwrap();
                // Neither is answered or hung up on.
                late.push((tcp, music));
            }
        }
    });
    Speaker { id: "tv".into(), name: "TV".into(), transport: Service { urn: "urn:schemas-upnp-org:service:AVTransport:1".into(), addr, path: "/".into() }, volume: None, pauses: true }
}

#[test]
fn a_tv_that_wants_music_before_it_answers_gets_it() {
    for busy in [0, 2] {
        let began = Instant::now();
        let mut session = Session::connect(&tv(busy)).unwrap();
        assert!(session.fetch.client.is_some());
        assert!(began.elapsed() < Duration::from_secs(3), "{busy}: {:?}", began.elapsed());
        // The same for a scrub.
        let began = Instant::now();
        session.load(&AtomicBool::new(false)).unwrap();
        assert!(session.fetch.client.is_some());
        assert!(began.elapsed() < Duration::from_secs(3), "{busy}, again: {:?}", began.elapsed());
    }
}
