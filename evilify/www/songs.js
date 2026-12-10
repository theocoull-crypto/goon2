// Every song is original, and every song is bad. That's the product.
const SONGS = [
  {
    id: "oh_my_god", title: "Oh My God I Can't Believe This", artist: "Gregory & The Disbelievers",
    plays: "4,812,000,001", note: "The entire song is one sentence. There is a key change.",
    lyrics: `[Intro, spoken, by a demon]
This song is called: Oh My God I Can't Believe This.

[Verse 1]
Oh my god, I can't believe this
Oh my god, I can't believe this
Oh my god, I can't believe this
Oh my god, I can't believe this

[Verse 2, whispered for no reason]
Oh my god. I can't believe this.
I genuinely cannot believe this.

[Bridge]
Oh... my... god...
Wait.
I actually can't believe this.

[KEY CHANGE]
OH MY GOD I CAN'T BELIEVE THIS
OH MY GOD I CAN'T BELIEVE THIS
(three singers, none of them in tune)

[Outro]
Believe...
I can't believe this.
*airhorn*`,
  },
  {
    id: "toaster", title: "My Toaster Left Me", artist: "Hank Crumbs",
    plays: "212", note: "Country. 3/4 time. Emotionally a toaster.",
    lyrics: `My toaster left me on a Tuesday night
She took the bread and she took the light
Now I eat my bread both cold and raw
Worst breakfast that I ever saw

[Harmonica solo, a semitone flat]

She said "you never clean my crumb tray out"
I said "baby, what is that about"
Now she's with a waffle iron named Steve
And I just sit here and grieve

She didn't even leave a note. Just crumbs.`,
  },
  {
    id: "recorder", title: "The Bus Is Late (Live)", artist: "Mr. Dobbins' 3rd Grade",
    plays: "31 (all parents)", note: "Recorded live in a cafeteria. Six recorders, zero agreement.",
    lyrics: `[Teacher]
Okay everyone, Mr. Dobbins' class is going to play their song now.
This one is called: The Bus Is Late.

[Recorders. So many recorders.]

[One child keeps going]

[Child]
Is it over?

[Polite applause]

[Teacher]
We are going to play it again.`,
  },
  {
    id: "microwave", title: "Is It Done Yet (Drop Mix)", artist: "DJ Defrost",
    plays: "88,888", note: "EDM. The drop is a microwave.",
    lyrics: `Yo. Is it done yet.

The food is getting hotter
The food is getting hotter
Hotter hotter hotter

DROP
*beep* *beep* *beep*

It is still cold in the middle.

Thirty more seconds
Thirty more seconds

Ow. Hot. Ow.`,
  },
  {
    id: "lego", title: "I Stepped On A Lego", artist: "Brick Ballad Machine",
    plays: "1,999,999", note: "An 80s power ballad. The guitar solo is a kazoo.",
    lyrics: `I was walking in the dark tonight
Barefoot and feeling all right
Then my foot found something small
And now I cannot walk at all

[Chorus]
AAAAAAAAH (lego)
AAAAAAAAH (lego)

[Kazoo solo with distortion pedal]

Why do they make the corners so pointy
WHYYYYY`,
  },
  {
    id: "aux", title: "My Turn On The Aux", artist: "Lil Bedtime",
    plays: "7 (mom)", note: "The hi-hat slowly drifts into a different song.",
    lyrics: `Mom said it is my turn on the aux

Yo yo yo it is my turn
Mom said so so you gotta learn
This beat is fire, like, actually
Please do not skip this, it is my song
I got a bike and it is blue
My dog is named Chicken, that is true
I can do a cartwheel, kinda
Can we get chicken nuggets for dinner
Skrrt skrrt
(That was the car noise)

Mom he skipped it`,
  },
  {
    id: "wifi", title: "The WiFi Password", artist: "Grandma (feat. Nobody)",
    plays: "403", note: "Lounge jazz. Grandma reads the password. Eventually.",
    lyrics: `Okay sweetie, the password.
It's on the back of the box.
Capital B.
No wait. Lowercase.
It's a B like boy. Or is that a D.
Seven. Seven. Four. Or is that a one.
Hold on, I need my other glasses.
Okay. Capital everything.
Did that work?
Well, try turning it off and on.
Not the computer. The house.
I love you. Call your mother.`,
  },
  {
    id: "jingle", title: "Evilify Premium Jingle", artist: "Evilify Corporate",
    plays: "every time you blink", note: "This is technically an ad. You added it to a playlist anyway.",
    lyrics: `E-VIL-I-FY PRE-MI-UM
Only costs your soul!
Skip unlimited ads! Just kidding. You can't.
Evilify Premium. Terms and conditions are cursed.`,
  },
];

const ADS = ["ad_silence", "ad_pigeon", "ad_toomany", "ad_bread", "jingle"];
